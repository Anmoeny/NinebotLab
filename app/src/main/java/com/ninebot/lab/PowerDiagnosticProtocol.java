package com.ninebot.lab;

/** Read-only F4 power snapshot; validity does not establish ECU cache freshness. */
final class PowerDiagnosticProtocol {
    static final int INDEX = 0xF4;
    static final int NORMALIZED_VALID = 1;
    static final int RAW_VALID = 2;
    static final int DIVISOR_VALID = 4;

    private PowerDiagnosticProtocol() { }

    static final class Sample {
        final int status;
        final int normalized;
        final int raw;
        final int divisor;
        final long tick;

        Sample(int status, int normalized, int raw, int divisor, long tick) {
            this.status = status;
            this.normalized = normalized;
            this.raw = raw;
            this.divisor = divisor;
            this.tick = tick;
        }

        boolean normalizedValid() { return (status & NORMALIZED_VALID) != 0; }
        boolean rawValid() { return (status & RAW_VALID) != 0; }
        boolean divisorValid() { return (status & DIVISOR_VALID) != 0; }
        String normalizedText() { return normalizedValid() ? Integer.toString(normalized) : "无效"; }
        String rawText() { return rawValid() ? Integer.toString(raw) : "无效"; }
        String divisorText() { return divisorValid() ? Integer.toString(divisor) : "无效"; }
    }

    static byte[] readRequest() {
        return new byte[]{0x5A, (byte) 0xA5, 0, 0x3E, 1, 0x70, (byte) INDEX};
    }

    static boolean isReply(byte[] frame) {
        if (frame == null || frame.length != 20 || (frame[0] & 255) != 0x5A
                || (frame[1] & 255) != 0xA5 || (frame[2] & 255) != 13
                || (frame[3] & 255) != 1 || (frame[4] & 255) != 0x3E
                || (frame[5] & 255) != 0x71 || (frame[6] & 255) != INDEX
                || (frame[7] & 255) != 1 || (frame[19] & 255) != 0xA5) return false;
        int flags = frame[8] & 255;
        if ((flags & ~7) != 0) return false;
        return (flags & NORMALIZED_VALID) == 0
                || ((flags & (RAW_VALID | DIVISOR_VALID)) == (RAW_VALID | DIVISOR_VALID)
                && signed16(frame, 13) > 0);
    }

    static Sample parseReply(byte[] frame) {
        if (!isReply(frame)) throw new IllegalArgumentException("F4 功率应答格式无效");
        return new Sample(frame[8] & 255, signed16(frame, 9), signed16(frame, 11), signed16(frame, 13),
                (frame[15] & 255L) | ((frame[16] & 255L) << 8) | ((frame[17] & 255L) << 16)
                        | ((frame[18] & 255L) << 24));
    }

    private static int signed16(byte[] frame, int offset) {
        return (short) ((frame[offset] & 255) | ((frame[offset + 1] & 255) << 8));
    }
}
