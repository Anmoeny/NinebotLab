package com.ninebot.lab;

/** F7 v2: enabling the display repair removes the 25 km/h numeric cap. */
final class DisplayCapProtocol {
    static final int INDEX = 0xF7;
    static final int VERSION = 2;
    static final int LIMIT_KMH = 25;

    private DisplayCapProtocol() { }

    static byte[] readRequest() { return frame(new byte[0]); }

    static byte[] setRequest(boolean enabled) {
        return frame(new byte[]{VERSION, (byte) (enabled ? 1 : 0), (byte) 0xA5});
    }

    private static byte[] frame(byte[] payload) {
        byte[] frame = new byte[7 + payload.length];
        frame[0] = 0x5A;
        frame[1] = (byte) 0xA5;
        frame[2] = (byte) payload.length;
        frame[3] = 0x3E;
        frame[4] = 1;
        frame[5] = 0x70;
        frame[6] = (byte) INDEX;
        System.arraycopy(payload, 0, frame, 7, payload.length);
        return frame;
    }

    static boolean isReply(byte[] frame) {
        return frame != null && frame.length == 10
                && (frame[0] & 255) == 0x5A && (frame[1] & 255) == 0xA5
                && frame[2] == 3 && frame[3] == 1 && (frame[4] & 255) == 0x3E
                && frame[5] == 0x71 && (frame[6] & 255) == INDEX
                && frame[7] == VERSION && (frame[8] & 255) <= 1
                && frame[9] == LIMIT_KMH;
    }

    static boolean readEnabled(byte[] frame) {
        if (!isReply(frame)) throw new IllegalArgumentException("仪表显示修复回执无效");
        return frame[8] == 1;
    }
}
