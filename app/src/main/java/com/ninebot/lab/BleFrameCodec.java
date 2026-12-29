package com.ninebot.lab;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 报文编解码：寄存器释义表 + 应答解析 + 明文帧校验。
 *
 * <p>调试台和报文手册共用这一份，别在两个页面各写一遍：
 * 手册里的帧发出去之后，回包要按同一张寄存器表才翻得出人话。
 */
public final class BleFrameCodec {

    private BleFrameCodec() {
    }

    public static final int CMD_READ = 0x01;
    public static final int CMD_READ_ACK = 0x04;
    public static final int CMD_WRITE_ACK = 0x05;

    /**
     * 寄存器释义：{板号, 寄存器, 名称, 换算系数（0=不换算）, 单位/备注}。
     * 与《九号 BLE 报文手册（可复制）》一致；同一寄存器号在不同板上含义不同，必须按板查。
     */
    public static final Object[][] REGISTERS = {
            // DIS 0x01 · 基础信息
            {0x01, 0x10, "整车序列号", 0d, ""},
            {0x01, 0x50, "仪表料号", 0d, ""},
            {0x01, 0xDA, "CPU ID", 0d, ""},
            {0x01, 0x1A, "仪表固件版本", 0d, ""},
            {0x01, 0x28, "MCU 固件", 0d, ""},
            {0x01, 0x4C, "ECU 固件", 0d, ""},
            {0x01, 0x30, "BMS1 固件", 0d, ""},
            {0x01, 0x31, "BMS2 固件", 0d, ""},
            {0x01, 0x32, "BMS3 固件", 0d, ""},
            {0x01, 0x5D, "充电器固件 / 限速锁", 0d, "两种含义，看车型"},
            {0x01, 0xD0, "ABS 固件", 0d, ""},
            {0x01, 0x86, "时区", 0d, ""},
            // DIS · 速度
            {0x01, 0x26, "当前车速", 0.1d, "km/h"},
            {0x01, 0x24, "本次最高车速", 0.1d, "km/h"},
            {0x01, 0x27, "平均车速", 0.1d, "km/h"},
            {0x01, 0x48, "额定最高车速", 0.1d, "km/h"},
            {0x01, 0x93, "限速值", 1d, "km/h"},
            {0x01, 0x74, "骑行模式", 0d, ""},
            // DIS · 电量 / 续航 / 里程 / 功率
            {0x01, 0xB5, "电量百分比", 1d, "%"},
            {0x01, 0x25, "剩余续航", 0.1d, "km"},
            {0x01, 0xAF, "精确续航", 0.1d, "km"},
            {0x01, 0xB7, "总里程", 0.001d, "km"},
            {0x01, 0xB9, "本次里程", 0.001d, "km"},
            {0x01, 0xBA, "本次骑行时长", 1d, "s"},
            {0x01, 0xBD, "当前功率", 0d, "单位未确认"},
            {0x01, 0x49, "最大功率", 0d, "单位未确认"},
            {0x01, 0x91, "充电功率", 0d, ""},
            {0x01, 0xB1, "铅酸电池电压", 0.1d, "V"},
            {0x01, 0x92, "电池类型", 0d, ""},
            // DIS · 灯光 / 声音 / 功能位
            {0x01, 0x75, "音量 / 音效", 0d, "低字节=音量"},
            {0x01, 0x76, "报警音量", 0d, ""},
            {0x01, 0x77, "报警灵敏度", 0d, "1–4，4 最高"},
            {0x01, 0x7B, "大灯亮度", 0d, ""},
            {0x01, 0x81, "大灯延时关闭", 0d, ""},
            {0x01, 0x8D, "手把灯模式", 0d, ""},
            {0x01, 0x8E, "手把 RGB 1", 0d, "4B"},
            {0x01, 0x9D, "手把 RGB 2", 0d, "4B"},
            {0x01, 0x84, "rCTLBool 控制位", 0d, "位掩码"},
            {0x01, 0x85, "rCTLBool2 控制位", 0d, "位掩码"},
            {0x01, 0x8A, "功能可见性位", 0d, "位掩码"},
            {0x01, 0x8C, "功能可见性位 2", 0d, "bit1=TCS"},
            {0x01, 0xA9, "功能可见性位 3", 0d, "位掩码"},
            {0x01, 0x9C, "功能可见性位 4", 0d, "位掩码"},
            {0x01, 0xB2, "rBool 通用布尔位", 0d, "位掩码"},
            {0x01, 0xAA, "rBool2 通用布尔位", 0d, "位掩码"},
            {0x01, 0x37, "rInfoBool2", 0d, "位掩码"},
            // MCU 0x02
            {0x02, 0x09, "MCU 最高车速", 1d, "km/h"},
            {0x02, 0x10, "MCU 料号", 0d, ""},
            {0x02, 0x22, "档位 1 配置块", 0d, "32B"},
            {0x02, 0x3A, "档位 2 配置块", 0d, "32B"},
            {0x02, 0x53, "限速安全锁", 0d, ""},
            {0x02, 0x55, "MCU 开关位（候选）", 0d, "4B · 两个 u16；写 0 关闭，未证实"},
            // BMS 0x05 / 0x06 / 0x07
            {0x05, 0x02, "电池状态标志", 0d, "4B 位掩码"},
            {0x05, 0x1A, "电池电压", 0d, "÷100 或 ÷10，需对表"},
            {0x05, 0x1B, "循环次数", 0d, ""},
            {0x05, 0x20, "生产日期", 0d, ""},
            {0x05, 0x26, "剩余容量", 0d, ""},
            {0x05, 0x27, "累计放电能量", 0.1d, "Wh"},
            {0x05, 0x2A, "累计容量", 0.1d, "Ah"},
            {0x05, 0x32, "SOC", 1d, "%"},
            {0x05, 0x7A, "深度亏电次数", 0d, ""},
            {0x06, 0x1A, "电池电压", 0d, "÷100 或 ÷10，需对表"},
            {0x06, 0x32, "SOC", 1d, "%"},
            {0x07, 0x1A, "电池电压", 0d, "÷100 或 ÷10，需对表"},
            {0x07, 0x32, "SOC", 1d, "%"},
            // ECU 0x09
            {0x09, 0x03, "电源状态", 0d, "bit3=已开机，bit2=主电池在线"},
            {0x09, 0x28, "ECU 料号", 0d, ""},
            // BLE 0x04
            {0x04, 0x68, "BLE 固件版本", 0d, ""},
            // HEP 0x11
            {0x11, 0x00, "开机灯效", 0d, "8B"},
            {0x11, 0x04, "关机灯效", 0d, "8B"},
            {0x11, 0x08, "当前灯效", 0d, "8B"},
            {0x11, 0x0C, "驻车灯效", 0d, "8B"},
    };

    public static List<String> decode(byte[] frame) {
        List<String> out = new ArrayList<>();
        if (frame.length < 5) {
            out.add("短帧，可能只是链路确认");
            return out;
        }
        int source = frame[3] & 0xFF;
        int target = frame[4] & 0xFF;
        int command = frame[5] & 0xFF;
        int register = frame.length > 6 ? frame[6] & 0xFF : -1;
        byte[] payload = frame.length > 7 ? Arrays.copyOfRange(frame, 7, frame.length) : new byte[0];

        String head = String.format(Locale.US, "板%02X → %02X · cmd 0x%02X", source, target, command);
        if (register >= 0) head += String.format(Locale.US, " · 寄存器 0x%02X", register);
        out.add(head);

        if (command == CMD_READ_ACK) {
            if (payload.length == 0) {
                out.add("读应答没有数据段");
                return out;
            }
            if (payload.length == 1) {
                out.add("读出错：0x" + String.format(Locale.US, "%02X", payload[0] & 0xFF)
                        + " = " + errorCode(payload[0] & 0xFF));
                return out;
            }
            out.add(describeRegister(source, register, payload));
            return out;
        }
        if (command == CMD_WRITE_ACK) {
            if (payload.length == 0) {
                out.add("写应答无数据段（按成功处理）");
            } else if (payload[0] == 0) {
                out.add("写入成功（00）");
            } else {
                out.add("写入被拒：0x" + String.format(Locale.US, "%02X", payload[0] & 0xFF)
                        + " = " + errorCode(payload[0] & 0xFF));
            }
            return out;
        }
        if (command == 0x0D) {
            out.add("rPowerData 功率数据包（布局未确认）");
            return out;
        }
        out.add("其他命令，按原始 hex 判断");
        return out;
    }

    public static String describeRegister(int board, int register, byte[] payload) {
        String raw = hexLine(payload);
        Object[] meta = lookup(board, register);
        if (meta == null) {
            return String.format(Locale.US, "板%02X 数据 ", board) + raw + "（该板寄存器未收录）";
        }
        String name = (String) meta[2];
        double scale = (Double) meta[3];
        String unit = (String) meta[4];
        long value = littleEndian(payload);

        StringBuilder text = new StringBuilder(name).append("：");
        if (scale > 0) {
            double scaled = value * scale;
            if (scale >= 1d) {
                text.append(String.format(Locale.US, "%.0f %s", scaled, unit));
            } else {
                text.append(String.format(Locale.US, "%.3f %s", scaled, unit));
            }
            text.append("（原值 ").append(value).append("）");
        } else if (looksPrintable(payload)) {
            text.append(new String(payload, java.nio.charset.StandardCharsets.US_ASCII));
        } else {
            text.append(value).append(" / 0x").append(Long.toHexString(value));
            if (payload.length == 2) {
                text.append(" · 0b").append(Long.toBinaryString(value));
            }
            if (!unit.isEmpty()) text.append(" · ").append(unit);
        }
        text.append(" · 原始 ").append(raw);
        return text.toString();
    }

    public static Object[] lookup(int board, int register) {
        for (Object[] entry : REGISTERS) {
            if ((Integer) entry[0] == board && (Integer) entry[1] == register) return entry;
        }
        return null;
    }

    public static long littleEndian(byte[] data) {
        long value = 0;
        for (int index = Math.min(data.length, 8) - 1; index >= 0; index--) {
            value = (value << 8) | (data[index] & 0xFFL);
        }
        return value;
    }

    public static boolean looksPrintable(byte[] data) {
        if (data.length < 4) return false;
        for (byte item : data) {
            int value = item & 0xFF;
            if (value == 0) return false;
            if (value < 0x20 || value > 0x7E) return false;
        }
        return true;
    }

    public static String errorCode(int code) {
        switch (code) {
            case 0x26: return "无此寄存器";
            case 0x01: return "无写权限";
            case 0x02: return "忙";
            case 0x03: return "地址越界";
            case 0x04: return "数据格式错";
            default: return "未收录错误码";
        }
    }

    public static byte[] appendChecksum(byte[] frame) {
        int sum = 0;
        for (int index = 2; index < frame.length; index++) sum += frame[index] & 0xFF;
        int checksum = (~sum) & 0xFFFF;
        byte[] out = Arrays.copyOf(frame, frame.length + 2);
        out[frame.length] = (byte) (checksum & 0xFF);
        out[frame.length + 1] = (byte) ((checksum >> 8) & 0xFF);
        return out;
    }

    public static String hexLine(byte[] data) {
        StringBuilder builder = new StringBuilder(data.length * 3 + 8);
        for (int index = 0; index < data.length; index++) {
            if (index > 0) builder.append(' ');
            builder.append(String.format(Locale.US, "%02X", data[index] & 0xFF));
        }
        builder.append("  (").append(data.length).append("B)");
        return builder.toString();
    }

    public static byte[] parseHex(String raw) {
        if (raw == null) return null;
        StringBuilder cleaned = new StringBuilder();
        for (int index = 0; index < raw.length(); index++) {
            char c = raw.charAt(index);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == ',' || c == ':') continue;
            if (c == '0' && index + 1 < raw.length()
                    && (raw.charAt(index + 1) == 'x' || raw.charAt(index + 1) == 'X')) {
                index++;
                continue;
            }
            boolean hexDigit = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!hexDigit) return null;
            cleaned.append(c);
        }
        if (cleaned.length() % 2 != 0) return null;
        byte[] result = new byte[cleaned.length() / 2];
        for (int index = 0; index < result.length; index++) {
            result[index] = (byte) Integer.parseInt(
                    cleaned.substring(index * 2, index * 2 + 2), 16);
        }
        return result;
    }
}
