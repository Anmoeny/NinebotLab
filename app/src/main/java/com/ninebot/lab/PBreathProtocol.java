package com.ninebot.lab;

/** Wire format for the DIS P-gear breathing-light color command. */
final class PBreathProtocol {
    static final int BOARD_ID = 0x01;
    static final int BT_ID = 0x3E;
    static final int COMMAND = 0x70;
    static final int ACK_COMMAND = 0x71;
    static final int INDEX = 0xF0;
    static final int MARKER = 0xA5;
    static final int DEFAULT_RED = 0xFF;
    static final int DEFAULT_GREEN = 0x69;
    static final int DEFAULT_BLUE = 0xB4;

    private PBreathProtocol() {
    }

    static byte[] setRequest(int red, int green, int blue) {
        checkChannel(red);
        checkChannel(green);
        checkChannel(blue);
        return frame(new byte[]{
                (byte) red,
                (byte) green,
                (byte) blue,
                (byte) MARKER
        });
    }

    static byte[] resetRequest() {
        return frame(new byte[]{0, 0, 0, 0});
    }

    static byte[] readRequest() {
        return frame(new byte[0]);
    }

    static boolean isReply(byte[] frame) {
        return frame != null
                && frame.length == 11
                && frame[0] == 0x5A
                && (frame[1] & 0xFF) == 0xA5
                && (frame[2] & 0xFF) == 4
                && (frame[3] & 0xFF) == BOARD_ID
                && (frame[4] & 0xFF) == BT_ID
                && (frame[5] & 0xFF) == ACK_COMMAND
                && (frame[6] & 0xFF) == INDEX
                && (frame[10] & 0xFF) == MARKER;
    }

    static int[] readColor(byte[] frame) {
        if (!isReply(frame)) {
            throw new IllegalArgumentException("P 档呼吸灯应答格式无效");
        }
        return new int[]{
                frame[7] & 0xFF,
                frame[8] & 0xFF,
                frame[9] & 0xFF
        };
    }

    static boolean replyMatches(byte[] frame, int red, int green, int blue) {
        return isReply(frame)
                && (frame[7] & 0xFF) == red
                && (frame[8] & 0xFF) == green
                && (frame[9] & 0xFF) == blue;
    }

    private static byte[] frame(byte[] payload) {
        byte[] result = new byte[7 + payload.length];
        result[0] = 0x5A;
        result[1] = (byte) 0xA5;
        result[2] = (byte) payload.length;
        result[3] = (byte) BT_ID;
        result[4] = (byte) BOARD_ID;
        result[5] = (byte) COMMAND;
        result[6] = (byte) INDEX;
        System.arraycopy(payload, 0, result, 7, payload.length);
        return result;
    }

    private static void checkChannel(int value) {
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException("RGB 通道必须在 0 到 255 之间");
        }
    }
}
