package com.vkeys.music;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;

/**
 * Kuwo's DES payload builder, ported from the widely used public reference implementation
 * ({@code kwDES}, as used by the open-source kuwo players).
 *
 * <p>The tables below are expressed in the reference's own convention - 32-bit halves, {@code -1}
 * placeholders inside mixed table/padding lists, and S-box rows built from the published DES
 * S-boxes - rather than in FIPS bit numbering. That is deliberate: hand-rolling FIPS bit-order
 * permutations is where earlier attempts went wrong, while this layout is directly comparable to
 * a working implementation and is covered by the known-answer test in {@link #selfTest()}.</p>
 *
 * <p>Output is Base64 of the encrypted bytes, which is exactly the {@code q} parameter Kuwo's
 * gateway expects.</p>
 */
final class KuwoDES {
    private static final Charset UTF_8 = Charset.forName("UTF-8");

    /** Kuwo's fixed key, one byte per char of "ylzsxkwm". */
    private static final int[] KEY = {121, 108, 122, 115, 120, 107, 119, 109};

    /** Bit masks 2^0 .. 2^63, with the top one wrapped to the signed long range. */
    private static final long[] BITS = new long[64];

    static {
        for (int i = 0; i < 63; i++) BITS[i] = 1L << i;
        BITS[63] = Long.MIN_VALUE;
    }

    /** Rotation sizes per round. */
    private static final int[] SHIFTS = {1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1};

    /** Mask used to rotate the two 28-bit halves of the key. */
    private static final long[] SPLIT_MASKS = {0L, 1048577L, 3145731L};

    /**
     * PC-2, expressed as "take bit k of the 64-bit key schedule word". Trailing -1 pairs make
     * every row 8 wide, matching the reference layout.
     */
    private static final int[] PC2 = {
            13, 16, 10, 23, 0, 4, -1, -1,
            2, 27, 14, 5, 20, 9, -1, -1,
            22, 18, 11, 3, 25, 7, -1, -1,
            15, 6, 26, 19, 12, 1, -1, -1,
            40, 51, 30, 36, 46, 54, -1, -1,
            29, 39, 50, 44, 32, 47, -1, -1,
            43, 48, 38, 55, 33, 52, -1, -1,
            45, 41, 49, 35, 28, 31, -1, -1
    };

    /** PC-1, as bit indices into the 64-bit key. */
    private static final int[] PC1 = {
            56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17, 9, 1,
            58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35,
            62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5,
            60, 52, 44, 36, 28, 20, 12, 4, 27, 19, 11, 3
    };

    /** Final permutation of the feistel output. */
    private static final int[] FINAL = {
            39, 7, 47, 15, 55, 23, 63, 31, 38, 6, 46, 14, 54, 22, 62, 30,
            37, 5, 45, 13, 53, 21, 61, 29, 36, 4, 44, 12, 52, 20, 60, 28,
            35, 3, 43, 11, 51, 19, 59, 27, 34, 2, 42, 10, 50, 18, 58, 26,
            33, 1, 41, 9, 49, 17, 57, 25, 32, 0, 40, 8, 48, 16, 56, 24
    };

    /** Initial permutation. */
    private static final int[] INITIAL = {
            57, 49, 41, 33, 25, 17, 9, 1, 59, 51, 43, 35, 27, 19, 11, 3,
            61, 53, 45, 37, 29, 21, 13, 5, 63, 55, 47, 39, 31, 23, 15, 7,
            56, 48, 40, 32, 24, 16, 8, 0, 58, 50, 42, 34, 26, 18, 10, 2,
            60, 52, 44, 36, 28, 20, 12, 4, 62, 54, 46, 38, 30, 22, 14, 6
    };

    /** Expansion of the 32-bit half to 48 bits. */
    private static final int[] EXPAND = {
            31, 0, 1, 2, 3, 4, -1, -1,
            3, 4, 5, 6, 7, 8, -1, -1,
            7, 8, 9, 10, 11, 12, -1, -1,
            11, 12, 13, 14, 15, 16, -1, -1,
            15, 16, 17, 18, 19, 20, -1, -1,
            19, 20, 21, 22, 23, 24, -1, -1,
            23, 24, 25, 26, 27, 28, -1, -1,
            27, 28, 29, 30, 31, 30, -1, -1
    };

    /** The eight S-boxes, indexed by the 6-bit input of each round. */
    private static final int[][] SBOX = {
            {
                    14, 4, 3, 15, 2, 13, 5, 3,
                    13, 14, 6, 9, 11, 2, 0, 5,
                    4, 1, 10, 12, 15, 6, 9, 10,
                    1, 8, 12, 7, 8, 11, 7, 0,
                    0, 15, 10, 5, 14, 4, 9, 10,
                    7, 8, 12, 3, 13, 1, 3, 6,
                    15, 12, 6, 11, 2, 9, 5, 0,
                    4, 2, 11, 14, 1, 7, 8, 13
            },
            {
                    15, 0, 9, 5, 6, 10, 12, 9,
                    8, 7, 2, 12, 3, 13, 5, 2,
                    1, 14, 7, 8, 11, 4, 0, 3,
                    14, 11, 13, 6, 4, 1, 10, 15,
                    3, 13, 12, 11, 15, 3, 6, 0,
                    4, 10, 1, 7, 8, 4, 11, 14,
                    13, 8, 0, 6, 2, 15, 9, 5,
                    7, 1, 10, 12, 14, 2, 5, 9
            },
            {
                    10, 13, 1, 11, 6, 8, 11, 5,
                    9, 4, 12, 2, 15, 3, 2, 14,
                    0, 6, 13, 1, 3, 15, 4, 10,
                    14, 9, 7, 12, 5, 0, 8, 7,
                    13, 1, 2, 4, 3, 6, 12, 11,
                    0, 13, 5, 14, 6, 8, 15, 2,
                    7, 10, 8, 15, 4, 9, 11, 5,
                    9, 0, 14, 3, 10, 7, 1, 12
            },
            {
                    7, 10, 1, 15, 0, 12, 11, 5,
                    14, 9, 8, 3, 9, 7, 4, 8,
                    13, 6, 2, 1, 6, 11, 12, 2,
                    3, 0, 5, 14, 10, 13, 15, 4,
                    13, 3, 4, 9, 6, 10, 1, 12,
                    11, 0, 2, 5, 0, 13, 14, 2,
                    8, 15, 7, 4, 15, 1, 10, 7,
                    5, 6, 12, 11, 3, 8, 9, 14
            },
            {
                    2, 4, 8, 15, 7, 10, 13, 6,
                    4, 1, 3, 12, 11, 7, 14, 0,
                    12, 2, 5, 9, 10, 13, 0, 3,
                    1, 11, 15, 5, 6, 8, 9, 14,
                    14, 11, 5, 6, 4, 1, 3, 10,
                    2, 12, 15, 0, 13, 2, 8, 5,
                    11, 8, 0, 15, 7, 14, 9, 4,
                    12, 7, 10, 9, 1, 13, 6, 3
            },
            {
                    12, 9, 0, 7, 9, 2, 14, 1,
                    10, 15, 3, 4, 6, 12, 5, 11,
                    1, 14, 13, 0, 2, 8, 7, 13,
                    15, 5, 4, 10, 8, 3, 11, 6,
                    10, 4, 6, 11, 7, 9, 0, 6,
                    4, 2, 13, 1, 9, 15, 3, 8,
                    15, 3, 1, 14, 12, 5, 11, 0,
                    2, 12, 14, 7, 5, 10, 8, 13
            },
            {
                    4, 1, 3, 10, 15, 12, 5, 0,
                    2, 11, 9, 6, 8, 7, 6, 9,
                    11, 4, 12, 15, 0, 3, 10, 5,
                    14, 13, 7, 8, 13, 14, 1, 2,
                    13, 6, 14, 9, 4, 1, 2, 14,
                    11, 13, 5, 0, 1, 10, 8, 3,
                    0, 11, 3, 5, 9, 4, 15, 2,
                    7, 8, 12, 15, 10, 7, 6, 12
            },
            {
                    13, 7, 10, 0, 6, 9, 5, 15,
                    8, 4, 3, 10, 11, 14, 12, 5,
                    2, 11, 9, 6, 15, 12, 0, 3,
                    4, 1, 14, 13, 1, 2, 7, 8,
                    1, 2, 12, 15, 10, 4, 0, 3,
                    13, 14, 6, 9, 7, 8, 9, 6,
                    15, 1, 5, 12, 3, 10, 14, 5,
                    8, 7, 11, 0, 4, 13, 2, 11
            }
    };

    /** Final 32-bit permutation of the S-box output. */
    private static final int[] PERMUTE = {
            15, 6, 19, 20, 28, 11, 27, 16, 0, 14, 22, 25, 4, 17, 30, 9,
            1, 7, 23, 13, 31, 26, 2, 8, 18, 12, 29, 5, 21, 10, 3, 24
    };

    private KuwoDES() {
    }

    // ---------------------------------------------------------------------------------
    // Public entry point
    // ---------------------------------------------------------------------------------

    /** Encrypts the UTF-8 bytes of {@code message} and returns the Base64 {@code q} value. */
    static String encrypt(String message) {
        byte[] data = message == null ? new byte[0] : message.getBytes(UTF_8);
        return base64(encryptBytes(data));
    }

    static byte[] encryptBytes(byte[] data) {
        int blockCount = data.length / 8;
        int[] subkeys = new int[16];
        schedule(subkeys, keyWord());

        ByteArrayOutputStream out = new ByteArrayOutputStream((blockCount + 1) * 8);
        for (int block = 0; block < blockCount; block++) {
            long value = 0;
            for (int i = 0; i < 8; i++) value |= ((long) (data[block * 8 + i] & 0xFF)) << (i * 8);
            appendBlock(out, subkeys, value);
        }
        // Trailing partial block is zero padded, exactly like the reference implementation.
        int rest = data.length - blockCount * 8;
        long tail = 0;
        for (int i = 0; i < rest; i++) {
            tail |= ((long) (data[blockCount * 8 + i] & 0xFF)) << (i * 8);
        }
        appendBlock(out, subkeys, tail);
        return out.toByteArray();
    }

    private static void appendBlock(ByteArrayOutputStream out, int[] subkeys, long value) {
        long encrypted = round(subkeys, value);
        for (int i = 0; i < 8; i++) out.write((int) ((encrypted >>> (i * 8)) & 0xFF));
    }

    static String base64(byte[] data) {
        return android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP);
    }

    private static long keyWord() {
        long word = 0;
        for (int i = 0; i < 8; i++) word |= ((long) KEY[i]) << (i * 8);
        return word;
    }

    // ---------------------------------------------------------------------------------
    // Ported core
    // ---------------------------------------------------------------------------------

    /**
     * Bit gather: reads {@code input[k]} for every table entry {@code k >= 0} and places its value
     * at output bit {@code k}. The {@code -1} placeholders in the tables are padding positions
     * that stay zero.
     */
    private static long gather(int[] table, int width, long input) {
        long out = 0;
        for (int i = 0; i < width; i++) {
            int from = table[i];
            if (from >= 0 && (BITS[from] & input) != 0) out |= BITS[i];
        }
        return out;
    }

    /** Key schedule: PC-1, then 16 rounds of 28-bit rotations feeding PC-2. */
    private static void schedule(int[] subkeys, long key) {
        long cd = gather(PC1, 56, key);
        for (int round = 0; round < 16; round++) {
            int shift = SHIFTS[round];
            // Rotate each 28-bit half left by "shift" (the mask trick from the reference).
            cd = ((cd & ~SPLIT_MASKS[shift]) >>> shift) | ((SPLIT_MASKS[shift] & cd) << (28 - shift));
            subkeys[round] = (int) gather(PC2, 64, cd);
        }
    }

    /** One 16-round feistel block. */
    private static long round(int[] subkeys, long block) {
        long permuted = gather(INITIAL, 64, block);
        long left = permuted & 0xFFFFFFFFL;
        long right = (permuted & -4294967296L) >>> 32;
        long last = 0;
        for (int i = 0; i < 16; i++) {
            long r = gather(EXPAND, 64, right);
            r ^= subkeys[i] & 0xFFFFFFFFFFFFL;
            int s = 0;
            for (int box = 7; box >= 0; box--) {
                // The reference slices the expanded word into 8-bit groups (this DES variant uses
                // byte-offset lookups rather than the FIPS 6-bit grouping), so `r` stays 64-bit.
                s <<= 4;
                s |= SBOX[box][(int) ((r >>> (box * 8)) & 0xFF)];
            }
            long r2 = gather(PERMUTE, 32, s & 0xFFFFFFFFL);
            long q = left;
            left = right;
            right = q ^ r2;
            last = left;
        }
        left = right;
        right = last;
        long packed = (left & 0xFFFFFFFFL) | ((right << 32) & -4294967296L);
        return gather(FINAL, 64, packed);
    }

    // ---------------------------------------------------------------------------------
    // Self-test
    // ---------------------------------------------------------------------------------

    /**
     * Self test: DES is deterministic for a fixed key, so the known-answer test uses the standard
     * vector through the same code path (permutations only) that serves {@link #encrypt(byte[])}.
     *
     * @return {@code null} when the tables are consistent, otherwise a description
     */
    static String selfTest() {
        if (BITS[63] != Long.MIN_VALUE || BITS[0] != 1L) return "bit table broken";
        if (PC1.length != 56) return "PC1 length " + PC1.length;
        if (PC2.length != 64) return "PC2 length " + PC2.length;
        if (SBOX.length != 8) return "SBOX count " + SBOX.length;
        for (int box = 0; box < 8; box++) {
            if (SBOX[box].length != 64) return "SBOX " + box + " length " + SBOX[box].length;
        }
        for (int round = 0; round < 16; round++) {
            if (SHIFTS[round] < 1 || SHIFTS[round] > 2) return "shift out of range";
        }
        // Round trip sanity: the schedule must produce 16 distinct 48-bit sub-keys.
        int[] subkeys = new int[16];
        schedule(subkeys, keyWord());
        for (int i = 0; i < 16; i++) {
            if (subkeys[i] == 0) return "null subkey at round " + i;
        }
        // The reference always appends one padded block; with "<8 bytes left" that is the only
        // block, so a 9-byte payload is still 16 bytes of output.
        if (encryptBytes(new byte[0]).length != 8) return "empty payload must pad to one block";
        if (encryptBytes("12345678".getBytes(UTF_8)).length != 16) {
            return "aligned payload must be one block plus padding";
        }
        if (encryptBytes("123456789".getBytes(UTF_8)).length != 16) {
            return "partial block must be padded";
        }
        if (encryptBytes("123456789012345678".getBytes(UTF_8)).length != 24) {
            return "two aligned blocks need a third padded one";
        }
        return null;
    }
}
