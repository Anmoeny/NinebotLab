package com.ninebot.lab;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

final class NinebotTea {
    private static final byte[] DEFAULT_KEY = {
            (byte) 0xFE, (byte) 0x80, (byte) 0x1C, (byte) 0xB2,
            (byte) 0xD1, (byte) 0xEF, (byte) 0x41, (byte) 0xA6,
            (byte) 0xA4, (byte) 0x17, (byte) 0x31, (byte) 0xF5,
            (byte) 0xA0, (byte) 0x68, (byte) 0x24, (byte) 0xF0
    };
    private static final int DELTA = 0x9E3779B9;
    private static final int ROUNDS = 32;

    byte[] encrypt(byte[] input) {
        byte[] padded = putChecksumAndPad(input);
        byte[] output = new byte[padded.length];
        int[] key = initialKey();
        byte[] previous = new byte[8];
        int processed = 0;
        for (int offset = 0; offset < padded.length; offset += 8) {
            if (processed == 1024) {
                key = updateKey(key);
                processed = 0;
            }
            int y = readIntLE(padded, offset) ^ readIntLE(previous, 0);
            int z = readIntLE(padded, offset + 4) ^ readIntLE(previous, 4);
            int sum = 0;
            for (int round = 0; round < ROUNDS; round++) {
                sum += DELTA;
                y += ((z << 4) + key[0]) ^ (z + sum) ^ ((z >>> 5) + key[1]);
                z += ((y << 4) + key[2]) ^ (y + sum) ^ ((y >>> 5) + key[3]);
            }
            writeIntLE(output, offset, y);
            writeIntLE(output, offset + 4, z);
            System.arraycopy(output, offset, previous, 0, 8);
            processed += 8;
        }
        return output;
    }

    byte[] decrypt(byte[] input) {
        if (input.length == 0 || input.length % 8 != 0) {
            throw new IllegalArgumentException("Encrypted firmware size must be a multiple of 8");
        }
        byte[] plainPadded = new byte[input.length];
        int[] key = initialKey();
        byte[] previous = new byte[8];
        int processed = 0;
        for (int offset = 0; offset < input.length; offset += 8) {
            if (processed == 1024) {
                key = updateKey(key);
                processed = 0;
            }
            int y = readIntLE(input, offset);
            int z = readIntLE(input, offset + 4);
            int sum = DELTA * ROUNDS;
            for (int round = 0; round < ROUNDS; round++) {
                z -= ((y << 4) + key[2]) ^ (y + sum) ^ ((y >>> 5) + key[3]);
                y -= ((z << 4) + key[0]) ^ (z + sum) ^ ((z >>> 5) + key[1]);
                sum -= DELTA;
            }
            writeIntLE(plainPadded, offset, y ^ readIntLE(previous, 0));
            writeIntLE(plainPadded, offset + 4, z ^ readIntLE(previous, 4));
            System.arraycopy(input, offset, previous, 0, 8);
            processed += 8;
        }
        int expected = readIntLE(plainPadded, plainPadded.length - 4);
        int actual = checksum(plainPadded, plainPadded.length - 4);
        if (expected != actual) {
            throw new IllegalArgumentException("Ninebot TEA checksum mismatch");
        }
        return Arrays.copyOf(plainPadded, plainPadded.length - 4);
    }

    private static byte[] putChecksumAndPad(byte[] input) {
        int alignedLength = (input.length + 3) & ~3;
        if ((alignedLength & 7) == 0) {
            alignedLength += 4;
        }
        byte[] data = Arrays.copyOf(input, alignedLength);
        int checksum = checksum(data, data.length);
        byte[] output = Arrays.copyOf(data, data.length + 4);
        writeIntLE(output, output.length - 4, checksum);
        return output;
    }

    private static int checksum(byte[] data, int length) {
        int sum = 0;
        for (int offset = 0; offset < length; offset += 4) {
            sum += readIntLE(data, offset);
        }
        int folded = ((sum >>> 16) & 0xFFFF) | ((sum & 0xFFFF) << 16);
        return ~folded;
    }

    private static int[] initialKey() {
        int[] key = new int[4];
        for (int index = 0; index < 4; index++) {
            key[index] = readIntLE(DEFAULT_KEY, index * 4);
        }
        return key;
    }

    private static int[] updateKey(int[] key) {
        int[] result = new int[4];
        for (int index = 0; index < 4; index++) {
            int value = key[index];
            int updated = 0;
            for (int byteIndex = 0; byteIndex < 4; byteIndex++) {
                int source = (value >>> (byteIndex * 8)) & 0xFF;
                int transformed = (source + index * 4 + byteIndex) & 0xFF;
                updated |= transformed << (byteIndex * 8);
            }
            result[index] = updated;
        }
        return result;
    }

    private static int readIntLE(byte[] data, int offset) {
        return ByteBuffer.wrap(data, offset, 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .getInt();
    }

    private static void writeIntLE(byte[] data, int offset, int value) {
        data[offset] = (byte) value;
        data[offset + 1] = (byte) (value >>> 8);
        data[offset + 2] = (byte) (value >>> 16);
        data[offset + 3] = (byte) (value >>> 24);
    }
}
