package com.ninebot.lab;

import java.util.Random;

/** 协议帧健壮性：畸形/截断包不能让 App 崩（只允许按规范拒绝）。 */
public final class ProtocolTest {
    static int pass = 0, fail = 0;

    static void check(String name, boolean ok) {
        if (ok) {
            pass++;
            System.out.println("  ok    " + name);
        } else {
            fail++;
            System.out.println("  FAIL  " + name);
        }
    }

    /** 允许 IllegalArgumentException / IllegalStateException（按规范拒绝），NPE 和越界算 bug。 */
    static void noCrash(String name, Runnable body) {
        try {
            body.run();
            check(name + " · 未崩", true);
        } catch (IllegalArgumentException e) {
            check(name + " · 按规范拒绝", true);
        } catch (NullPointerException e) {
            check(name + " · NPE: " + e, false);
        } catch (ArrayIndexOutOfBoundsException e) {
            check(name + " · 越界: " + e, false);
        } catch (Throwable t) {
            check(name + " · 异常: " + t, false);
        }
    }

    public static void main(String[] args) {
        displayCap();
        pbreath();
        powerPeak();
        throttle();
        System.out.println();
        System.out.println("通过 " + pass + " / 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    static void displayCap() {
        System.out.println("[DisplayCapProtocol]");
        byte[] set = DisplayCapProtocol.setRequest(true);
        check("setRequest 帧长 10", set.length == 10);
        check("readRequest 帧长 7", DisplayCapProtocol.readRequest().length == 7);

        byte[] reply = new byte[10];
        reply[0] = 0x5A;
        reply[1] = (byte) 0xA5;
        reply[2] = 3;
        reply[3] = 1;
        reply[4] = 0x3E;
        reply[5] = 0x71;
        reply[6] = (byte) DisplayCapProtocol.INDEX;
        reply[7] = DisplayCapProtocol.VERSION;
        reply[8] = 1;
        reply[9] = DisplayCapProtocol.LIMIT_KMH;
        check("合法回执被识别", DisplayCapProtocol.isReply(reply));
        check("readEnabled = true", DisplayCapProtocol.readEnabled(reply));
        reply[8] = 0;
        check("readEnabled = false", !DisplayCapProtocol.readEnabled(reply));
        reply[9] = 26;
        check("限速字节不符 → 拒绝", !DisplayCapProtocol.isReply(reply));

        noCrash("isReply(null)", () -> DisplayCapProtocol.isReply(null));
        noCrash("isReply(空)", () -> DisplayCapProtocol.isReply(new byte[0]));
        noCrash("isReply(9B)", () -> DisplayCapProtocol.isReply(new byte[9]));
        noCrash("readEnabled(null)", () -> DisplayCapProtocol.readEnabled(null));
        noCrash("readEnabled(短帧)", () -> DisplayCapProtocol.readEnabled(new byte[3]));
    }

    static void pbreath() {
        System.out.println("[PBreathProtocol]");
        byte[] req = PBreathProtocol.setRequest(0xFF, 0x69, 0xB4);
        check("setRequest 帧长 > 7", req.length > 7);
        check("readRequest 帧长 7", PBreathProtocol.readRequest().length == 7);
        check("resetRequest 帧长 11（4B payload）", PBreathProtocol.resetRequest().length == 11);
        check("setRequest 帧长 11", PBreathProtocol.setRequest(1, 2, 3).length == 11);
        noCrash("isReply(null)", () -> PBreathProtocol.isReply(null));
        noCrash("isReply(空)", () -> PBreathProtocol.isReply(new byte[0]));
        noCrash("replyMatches(null)", () -> PBreathProtocol.replyMatches(null, 1, 2, 3));
        noCrash("replyMatches(短帧)", () -> PBreathProtocol.replyMatches(new byte[2], 1, 2, 3));
        Random random = new Random(1);
        for (int i = 0; i < 200; i++) {
            byte[] junk = new byte[random.nextInt(16)];
            random.nextBytes(junk);
            noCrash("随机 " + junk.length + "B", () -> PBreathProtocol.isReply(junk));
        }
    }

    static void powerPeak() {
        System.out.println("[PowerPeakProtocol]");
        check("readRequest 帧长 7", PowerPeakProtocol.readRequest().length == 7);
        check("clearPeakRequest 帧长 15", PowerPeakProtocol.clearPeakRequest().length == 15);
        noCrash("isReply(null)", () -> PowerPeakProtocol.isReply(null));
        noCrash("parseReply(null)", () -> PowerPeakProtocol.parseReply(null));
        noCrash("parseReply(空)", () -> PowerPeakProtocol.parseReply(new byte[0]));
        Random random = new Random(2);
        for (int i = 0; i < 200; i++) {
            byte[] junk = new byte[random.nextInt(24)];
            random.nextBytes(junk);
            noCrash("随机 " + junk.length + "B parse", () -> PowerPeakProtocol.parseReply(junk));
        }
    }

    static void throttle() {
        System.out.println("[ThrottleLightingProtocol]");
        check("readSettingsRequest 帧长 7", ThrottleLightingProtocol.readSettingsRequest().length == 7);
        check("resetSettingsRequest 帧长 19", ThrottleLightingProtocol.resetSettingsRequest().length == 19);
        noCrash("null 解析", () -> ThrottleLightingProtocol.readSettingsRequest());
    }
}
