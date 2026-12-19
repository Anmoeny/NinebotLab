package com.ninebot.lab;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * High-speed TFT OTA client over the vehicle's official Wi-Fi P2P GO TCP server
 * (192.168.1.1:16868, plaintext 5A A5 com_protocol v3, 128-packet ACK window).
 */
final class TftWifiOtaClient {
    static final int TCP_PORT = 16868;

    private volatile Socket activeSocket;
    private volatile OutputStream activeOut;
    private volatile boolean cancelled;

    /** 中止 Wi-Fi 写入：关闭 TCP，传输线程随即抛错退出。 */
    void cancel() {
        cancelled = true;
        // 断开之前先补一条 IAP RESET，让仪表自己退出刷写画面
        OutputStream out = activeOut;
        if (out != null) {
            try {
                writeFrame(out, CMD_IAP_RESET, 0, new byte[0]);
                out.flush();
                Thread.sleep(150);
            } catch (Exception ignored) {
            }
        }
        activeOut = null;
        Socket socket = activeSocket;
        activeSocket = null;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
    static final String DEFAULT_IP = "192.168.1.1";

    private static final int SRC_APP = 0x3E;
    private static final int DST_TFT = 0x23;
    private static final int CMD_IAP_BEGIN = 0x07;
    private static final int CMD_IAP_WRITE = 0x08;
    private static final int CMD_IAP_CRC = 0x09;
    private static final int CMD_IAP_RESET = 0x0A;
    private static final int CMD_RESPONSE = 0x0B;

    private static final int PACKET_SIZE = 128;
    private static final int DEFAULT_WINDOW = 128;
    private static final int WIFI_CONNECT_TIMEOUT_SECONDS = 45;
    private static final int SOCKET_CONNECT_TIMEOUT_MS = 8000;
    private static final int BEGIN_TIMEOUT_MS = 8000;
    private static final int WRITE_TIMEOUT_MS = 10000;
    private static final int VERIFY_TIMEOUT_MS = 20000;
    private static final long PROGRESS_MIN_INTERVAL_MS = 80;

    static final class WifiInfo {
        final String ssid;
        final String password;
        final String ip;

        WifiInfo(String ssid, String password, String ip) {
            this.ssid = ssid;
            this.password = password;
            this.ip = (ip == null || ip.isEmpty()) ? DEFAULT_IP : ip;
        }
    }

    CompletableFuture<Void> startWifiOta(
            Context context,
            WifiInfo wifiInfo,
            byte[] firmware,
            VehicleBleClient.TftOtaListener listener
    ) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        if (wifiInfo == null || wifiInfo.ssid == null || wifiInfo.ssid.isEmpty()) {
            result.completeExceptionally(new IllegalStateException("未获取到有效车机 Wi-Fi SSID"));
            return result;
        }
        if (firmware == null || firmware.length == 0) {
            result.completeExceptionally(new IllegalArgumentException("TFT 固件为空"));
            return result;
        }
        cancelled = false;
        Context appContext = context.getApplicationContext();
        Thread thread = new Thread(() -> {
            try {
                runWifiOta(appContext, wifiInfo, firmware, listener);
                result.complete(null);
            } catch (Throwable error) {
                result.completeExceptionally(error);
            }
        }, "tft-wifi-ota");
        thread.setDaemon(true);
        thread.start();
        return result;
    }

    private void runWifiOta(
            Context context,
            WifiInfo wifiInfo,
            byte[] firmware,
            VehicleBleClient.TftOtaListener listener
    ) throws Exception {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        ConnectivityManager.NetworkCallback networkCallback = null;
        Socket socket = null;
        try {
            Network boundNetwork = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cm != null) {
                listener.onStage("正在连接车机 Wi-Fi：" + wifiInfo.ssid + "（请在系统弹窗点“连接”）…");
                WifiNetworkSpecifier.Builder specBuilder = new WifiNetworkSpecifier.Builder()
                        .setSsid(wifiInfo.ssid);
                if (wifiInfo.password != null && !wifiInfo.password.isEmpty()) {
                    specBuilder.setWpa2Passphrase(wifiInfo.password);
                }
                NetworkRequest request = new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .setNetworkSpecifier(specBuilder.build())
                        .build();

                CountDownLatch latch = new CountDownLatch(1);
                AtomicReference<Network> networkRef = new AtomicReference<>();
                AtomicReference<String> unavailableRef = new AtomicReference<>();
                networkCallback = new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(Network network) {
                        networkRef.set(network);
                        latch.countDown();
                    }

                    @Override
                    public void onUnavailable() {
                        unavailableRef.set("车机 Wi-Fi 连接被取消或未搜索到热点 " + wifiInfo.ssid);
                        latch.countDown();
                    }
                };
                cm.requestNetwork(request, networkCallback, WIFI_CONNECT_TIMEOUT_SECONDS * 1000);
                if (!latch.await(WIFI_CONNECT_TIMEOUT_SECONDS + 2L, TimeUnit.SECONDS)) {
                    throw new IOException("等待连接车机 Wi-Fi 超时（" + wifiInfo.ssid + "）");
                }
                if (unavailableRef.get() != null) {
                    throw new IOException(unavailableRef.get());
                }
                boundNetwork = networkRef.get();
                if (boundNetwork == null) {
                    throw new IOException("未获取到车机 Wi-Fi 网络实例");
                }
                // Give AP Wi-Fi stack a brief moment to settle ARP/DHCP
                Thread.sleep(350);
            } else {
                listener.onStage("正在直连车机 Wi-Fi：" + wifiInfo.ip + ":" + TCP_PORT
                        + "（请先手动连接热点 " + wifiInfo.ssid + " / 密码 " + wifiInfo.password + "）");
            }

            listener.onStage("Wi-Fi 已就绪，正在连接 TCP " + wifiInfo.ip + ":" + TCP_PORT + "…");
            socket = connectWithRetry(boundNetwork, wifiInfo.ip, TCP_PORT);
            activeSocket = socket;
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(BEGIN_TIMEOUT_MS);

            InputStream in = new BufferedInputStream(socket.getInputStream(), 4096);
            OutputStream out = new BufferedOutputStream(socket.getOutputStream(), 32768);
            activeOut = out;

            // 1. IAP_BEGIN (cmd=0x07, payload = u32_le(size) + md5[16])
            byte[] firmwareMd5 = MessageDigest.getInstance("MD5").digest(firmware);
            int crc = calculateIapCrc(firmware);
            byte[] beginPayload = ByteBuffer.allocate(4 + firmwareMd5.length)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(firmware.length)
                    .put(firmwareMd5)
                    .array();

            listener.onStage("TFT Wi-Fi OTA：发送 IAP BEGIN（size=" + firmware.length + "）");
            writeFrame(out, CMD_IAP_BEGIN, 0, beginPayload);
            out.flush();

            byte[] beginResp = readResponse(in);
            int beginStatus = beginResp[6] & 0xFF;
            if (beginStatus != 0) {
                throw new IllegalStateException("TFT Wi-Fi IAP BEGIN 失败，status=" + beginStatus);
            }
            byte[] beginData = responsePayload(beginResp);
            int responsePackCount = beginData.length >= 3
                    ? readU16Le(beginData, 1)
                    : DEFAULT_WINDOW;
            if (responsePackCount <= 0 || responsePackCount > 255) {
                responsePackCount = DEFAULT_WINDOW;
            }
            int resumeIndex = -1;
            if (beginData.length >= 7) {
                resumeIndex = readI32Le(beginData, 3);
            }

            int packetCount = (firmware.length + PACKET_SIZE - 1) / PACKET_SIZE;
            int packetIndex = resumeIndex >= 0 ? resumeIndex + 1 : 0;
            if (packetIndex < 0 || packetIndex > packetCount) {
                throw new IllegalStateException("TFT Wi-Fi 断点索引非法：" + resumeIndex + "/" + packetCount);
            }
            listener.onStage("TFT Wi-Fi IAP BEGIN 成功；window=" + responsePackCount
                    + "，resume=" + resumeIndex + "，共 " + packetCount + " 包");

            // 2. IAP_WRITE (cmd=0x08, 128B per packet, ACK every responsePackCount packets or last packet)
            socket.setSoTimeout(WRITE_TIMEOUT_MS);
            int retryCount = 0;
            long lastProgressAt = 0L;
            int lastPercent = -1;
            while (packetIndex < packetCount) {
                int windowEnd = Math.min(
                        packetCount - 1,
                        ((packetIndex / responsePackCount) + 1) * responsePackCount - 1
                );
                for (int idx = packetIndex; idx <= windowEnd; idx++) {
                    int offset = idx * PACKET_SIZE;
                    int length = Math.min(PACKET_SIZE, firmware.length - offset);
                    byte[] chunk = Arrays.copyOfRange(firmware, offset, offset + length);
                    int indexField = idx % responsePackCount;
                    writeFrame(out, CMD_IAP_WRITE, indexField, chunk);
                    // Flush every 4 packets (~548B) to match AP's 512B read / 1024B kfifo cleanly
                    if (((idx - packetIndex + 1) & 3) == 0) {
                        out.flush();
                    }
                }
                out.flush();

                byte[] writeResp = readResponse(in);
                int ackStatus = writeResp[6] & 0xFF;
                byte[] respData = responsePayload(writeResp);
                int ackedIndex = respData.length >= 4 ? readI32Le(respData, 0) : windowEnd;

                if (ackStatus == 5 && retryCount < 5) {
                    retryCount++;
                    packetIndex = (ackedIndex >= -1 && ackedIndex < packetCount)
                            ? ackedIndex + 1
                            : packetIndex;
                    listener.onStage("TFT Wi-Fi 请求重传（" + retryCount + "/5），从包 " + packetIndex + " 继续");
                    continue;
                }
                if (ackStatus != 0) {
                    throw new IllegalStateException("TFT Wi-Fi IAP WRITE 失败，status=" + ackStatus
                            + "，packet=" + windowEnd);
                }

                retryCount = 0;
                packetIndex = windowEnd + 1;
                int percent = Math.min(99, (int) (packetIndex * 100L / packetCount));
                long now = SystemClock.elapsedRealtime();
                if (percent != lastPercent
                        || packetIndex == packetCount
                        || now - lastProgressAt >= PROGRESS_MIN_INTERVAL_MS) {
                    lastPercent = percent;
                    lastProgressAt = now;
                    listener.onProgress(percent, packetIndex, packetCount);
                }
            }

            // 3. IAP_VERIFY (cmd=0x09)
            socket.setSoTimeout(VERIFY_TIMEOUT_MS);
            byte[] crcPayload = ByteBuffer.allocate(4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(crc)
                    .array();
            listener.onStage("TFT Wi-Fi 传输完成，校验固件 MD5…");
            writeFrame(out, CMD_IAP_CRC, 0, crcPayload);
            out.flush();

            byte[] verifyResp = readResponse(in);
            int verifyStatus = verifyResp[6] & 0xFF;
            if (verifyStatus != 0) {
                throw new IllegalStateException("TFT Wi-Fi 校验失败，status=" + verifyStatus);
            }

            // 4. IAP_RESET (cmd=0x0A)
            listener.onStage("TFT Wi-Fi 校验通过，发送重启刷写指令…");
            writeFrame(out, CMD_IAP_RESET, 0, new byte[0]);
            out.flush();
            Thread.sleep(600);
            listener.onProgress(100, packetCount, packetCount);
            listener.onStage("TFT Wi-Fi 高速 OTA 完成，等待仪表自动重启刷写");
        } finally {
            activeOut = null;
            activeSocket = null;
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
            if (cm != null && networkCallback != null) {
                try {
                    cm.unregisterNetworkCallback(networkCallback);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static Socket connectWithRetry(Network network, String ip, int port) throws IOException, InterruptedException {
        IOException lastError = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            Socket socket = null;
            try {
                socket = network != null
                        ? network.getSocketFactory().createSocket()
                        : new Socket();
                socket.connect(new InetSocketAddress(ip, port), SOCKET_CONNECT_TIMEOUT_MS);
                return socket;
            } catch (IOException error) {
                lastError = error;
                if (socket != null) {
                    try {
                        socket.close();
                    } catch (IOException ignored) {
                    }
                }
                Thread.sleep(400);
            }
        }
        throw new IOException("无法连接车机 TCP " + ip + ":" + port
                + (lastError != null && lastError.getMessage() != null ? "（" + lastError.getMessage() + "）" : ""),
                lastError);
    }

    private static void writeFrame(OutputStream out, int cmd, int index, byte[] payload) throws IOException {
        int len = payload.length;
        byte[] frame = new byte[9 + len];
        frame[0] = 0x5A;
        frame[1] = (byte) 0xA5;
        frame[2] = (byte) (len & 0xFF);
        frame[3] = (byte) SRC_APP;
        frame[4] = (byte) DST_TFT;
        frame[5] = (byte) (cmd & 0xFF);
        frame[6] = (byte) (index & 0xFF);
        if (len > 0) {
            System.arraycopy(payload, 0, frame, 7, len);
        }
        int sum = 0;
        for (int i = 2; i < 7 + len; i++) {
            sum += frame[i] & 0xFF;
        }
        int csum = (~sum) & 0xFFFF;
        frame[7 + len] = (byte) (csum & 0xFF);
        frame[8 + len] = (byte) ((csum >> 8) & 0xFF);
        out.write(frame);
    }

    private static byte[] readResponse(InputStream in) throws IOException {
        while (true) {
            int b0 = in.read();
            if (b0 < 0) {
                throw new EOFException("车机 TCP 连接已断开");
            }
            if (b0 != 0x5A) {
                continue;
            }
            int b1 = in.read();
            if (b1 < 0) {
                throw new EOFException("车机 TCP 连接已断开");
            }
            if (b1 != 0xA5) {
                continue;
            }
            int len = in.read();
            if (len < 0) {
                throw new EOFException("车机 TCP 连接已断开");
            }
            byte[] frame = new byte[9 + len];
            frame[0] = 0x5A;
            frame[1] = (byte) 0xA5;
            frame[2] = (byte) len;
            readFully(in, frame, 3, 6 + len);

            int sum = 0;
            for (int i = 2; i < 7 + len; i++) {
                sum += frame[i] & 0xFF;
            }
            int expectedCsum = (~sum) & 0xFFFF;
            int actualCsum = (frame[7 + len] & 0xFF) | ((frame[8 + len] & 0xFF) << 8);
            if (expectedCsum != actualCsum) {
                throw new IOException(String.format(
                        Locale.US,
                        "TFT Wi-Fi 响应校验失败：expected=0x%04X actual=0x%04X",
                        expectedCsum,
                        actualCsum
                ));
            }
            if ((frame[3] & 0xFF) == DST_TFT && (frame[5] & 0xFF) == CMD_RESPONSE) {
                return frame;
            }
        }
    }

    private static void readFully(InputStream in, byte[] buffer, int offset, int length) throws IOException {
        int remaining = length;
        int pos = offset;
        while (remaining > 0) {
            int read = in.read(buffer, pos, remaining);
            if (read < 0) {
                throw new EOFException("车机 TCP 响应截断");
            }
            pos += read;
            remaining -= read;
        }
    }

    private static byte[] responsePayload(byte[] frame) {
        int len = frame[2] & 0xFF;
        if (len <= 0 || frame.length < 7 + len) {
            return new byte[0];
        }
        return Arrays.copyOfRange(frame, 7, 7 + len);
    }

    private static int readU16Le(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static int readI32Le(byte[] data, int offset) {
        return (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
    }

    private static int calculateIapCrc(byte[] firmware) {
        int sum = 0;
        for (byte value : firmware) {
            sum += value & 0xFF;
        }
        return ~sum;
    }
}
