package com.ninebot.lab;

/** DIS v601 independent parking and running-light settings. */
final class LightingProtocol {
    static final int BOARD_ID = 0x01;
    static final int BT_ID = 0x3E;
    static final int COMMAND = 0x70;
    static final int ACK_COMMAND = 0x71;
    static final int INDEX = 0xF1;
    static final int MARKER = 0xA5;
    static final int VERSION = 4;
    static final int PARKING = 0;
    static final int RUNNING = 1;
    static final int SOLID = 0;
    static final int STROBE = 1;
    static final int BREATHING = 2;
    static final int ALTERNATING = 3;
    static final int RAINBOW = 4;
    static final int DEFAULT_STROBE_HZ = 4;
    static final int MIN_STROBE_HZ = 1;
    static final int MAX_STROBE_HZ = 10;

    private LightingProtocol() {
    }

    static final class State {
        final int zone;
        final int mode;
        final int red;
        final int green;
        final int blue;
        final int secondRed;
        final int secondGreen;
        final int secondBlue;
        final int strobeHz;

        State(int zone, int mode, int red, int green, int blue) {
            this(zone, mode, red, green, blue, red, green, blue, DEFAULT_STROBE_HZ);
        }

        State(int zone, int mode, int red, int green, int blue,
                int secondRed, int secondGreen, int secondBlue) {
            this(zone, mode, red, green, blue, secondRed, secondGreen, secondBlue,
                    DEFAULT_STROBE_HZ);
        }

        State(int zone, int mode, int red, int green, int blue,
                int secondRed, int secondGreen, int secondBlue, int strobeHz) {
            checkZone(zone);
            checkMode(mode);
            checkChannel(red);
            checkChannel(green);
            checkChannel(blue);
            checkChannel(secondRed);
            checkChannel(secondGreen);
            checkChannel(secondBlue);
            checkStrobeHz(strobeHz);
            this.zone = zone;
            this.mode = mode;
            this.red = red;
            this.green = green;
            this.blue = blue;
            this.secondRed = secondRed;
            this.secondGreen = secondGreen;
            this.secondBlue = secondBlue;
            this.strobeHz = strobeHz;
        }

        int rgb() {
            return 0xFF000000 | (red << 16) | (green << 8) | blue;
        }

        int secondRgb() {
            return 0xFF000000 | (secondRed << 16) | (secondGreen << 8) | secondBlue;
        }

        boolean sameSetting(State other) {
            return other != null && zone == other.zone && mode == other.mode
                    && red == other.red && green == other.green && blue == other.blue
                    && secondRed == other.secondRed && secondGreen == other.secondGreen
                    && secondBlue == other.secondBlue && strobeHz == other.strobeHz;
        }
    }

    static State defaultState(int zone) {
        checkZone(zone);
        return zone == PARKING
                ? new State(zone, BREATHING, 255, 105, 180, 0, 215, 255, DEFAULT_STROBE_HZ)
                : new State(zone, SOLID, 135, 206, 250, 255, 79, 216, DEFAULT_STROBE_HZ);
    }

    static int alternatingSecondColor(int zone) {
        checkZone(zone);
        return zone == PARKING ? 0xFF00D7FF : 0xFFFF4FD8;
    }

    static int distinctSecondColor(int zone, int firstColor) {
        int suggested = alternatingSecondColor(zone);
        if (suggested != firstColor) return suggested;
        return 0xFF000000 | ((firstColor ^ 0x00FFFFFF) & 0x00FFFFFF);
    }

    static final class Settings {
        final State parking;
        final State running;

        Settings(State parking, State running) {
            if (parking == null || parking.zone != PARKING
                    || running == null || running.zone != RUNNING) {
                throw new IllegalArgumentException("灯效设置必须包含 P 档灯与行车灯");
            }
            this.parking = parking;
            this.running = running;
        }

        State state(int zone) {
            checkZone(zone);
            return zone == PARKING ? parking : running;
        }

        Settings with(State replacement) {
            if (replacement == null) {
                throw new IllegalArgumentException("灯效设置不能为空");
            }
            return replacement.zone == PARKING
                    ? new Settings(replacement, running) : new Settings(parking, replacement);
        }

        boolean sameSetting(Settings other) {
            return other != null && parking.sameSetting(other.parking)
                    && running.sameSetting(other.running);
        }
    }

    static Settings defaults() {
        return new Settings(defaultState(PARKING), defaultState(RUNNING));
    }

    static byte[] setRequest(Settings settings) {
        if (settings == null) {
            throw new IllegalArgumentException("灯效设置不能为空");
        }
        State parking = settings.parking;
        State running = settings.running;
        return frame(new byte[]{VERSION, (byte) packMode(parking.mode, parking.strobeHz),
                (byte) parking.red, (byte) parking.green, (byte) parking.blue,
                (byte) parking.secondRed, (byte) parking.secondGreen, (byte) parking.secondBlue,
                (byte) packMode(running.mode, running.strobeHz), (byte) running.red, (byte) running.green,
                (byte) running.blue, (byte) running.secondRed, (byte) running.secondGreen,
                (byte) running.secondBlue, (byte) MARKER});
    }

    static byte[] readRequest() {
        return frame(new byte[0]);
    }

    static byte[] resetRequest() {
        return frame(new byte[16]);
    }

    static boolean isReply(byte[] value) {
        return value != null && value.length == 23
                && value[0] == 0x5A && (value[1] & 255) == 0xA5
                && (value[2] & 255) == 16
                && (value[3] & 255) == BOARD_ID && (value[4] & 255) == BT_ID
                && (value[5] & 255) == ACK_COMMAND && (value[6] & 255) == INDEX
                && (value[7] & 255) == VERSION
                && isPackedModeValid(value[8] & 255) && isPackedModeValid(value[15] & 255)
                && (value[22] & 255) == MARKER;
    }

    static Settings readSettings(byte[] value) {
        if (!isReply(value)) {
            throw new IllegalArgumentException("灯效应答格式或版本无效");
        }
        return new Settings(
                new State(PARKING, unpackMode(value[8] & 255), value[9] & 255,
                        value[10] & 255, value[11] & 255, value[12] & 255,
                        value[13] & 255, value[14] & 255,
                        unpackStrobeHz(value[8] & 255)),
                new State(RUNNING, unpackMode(value[15] & 255), value[16] & 255,
                        value[17] & 255, value[18] & 255, value[19] & 255,
                        value[20] & 255, value[21] & 255,
                        unpackStrobeHz(value[15] & 255)));
    }

    static int packMode(int mode, int strobeHz) {
        checkMode(mode);
        checkStrobeHz(strobeHz);
        return mode | ((strobeHz - MIN_STROBE_HZ) << 3);
    }

    static int unpackMode(int packed) { return packed & 7; }
    static int unpackStrobeHz(int packed) { return ((packed >>> 3) & 15) + MIN_STROBE_HZ; }

    static boolean isPackedModeValid(int packed) {
        return (packed & 0x80) == 0 && unpackMode(packed) <= RAINBOW
                && unpackStrobeHz(packed) <= MAX_STROBE_HZ;
    }

    static String zoneName(int zone) {
        checkZone(zone);
        return zone == PARKING ? "P 档灯" : "行车灯";
    }

    static String modeName(int mode) {
        checkMode(mode);
        return new String[]{"常亮", "爆闪", "呼吸", "双色交替", "彩虹"}[mode];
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

    private static void checkZone(int zone) {
        if (zone != PARKING && zone != RUNNING) {
            throw new IllegalArgumentException("灯效区域无效");
        }
    }

    private static void checkMode(int mode) {
        if (mode < SOLID || mode > RAINBOW) {
            throw new IllegalArgumentException("灯效模式无效");
        }
    }

    private static void checkStrobeHz(int value) {
        if (value < MIN_STROBE_HZ || value > MAX_STROBE_HZ) {
            throw new IllegalArgumentException("爆闪频率须为 1 到 10 Hz");
        }
    }

    private static void checkChannel(int value) {
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException("RGB 通道必须在 0 到 255 之间");
        }
    }
}
