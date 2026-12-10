package com.haoz.openwork.common.id;

import java.security.SecureRandom;

/**
 * Crockford Base32 26 位 ULID 生成器，支持带业务前缀生成稳定主键（如 org_、usr_、gwk_）。
 *
 * @author haoz
 * @date 2026-12-10
 */
public final class UlidGenerator {

    private static final char[] ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz".toCharArray();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private UlidGenerator() {
    }

    /**
     * 生成 26 位小写 ULID。
     */
    public static String nextUlid() {
        long time = System.currentTimeMillis();
        char[] chars = new char[26];
        // 前 10 位编码 48 位毫秒时间戳
        for (int i = 9; i >= 0; i--) {
            chars[i] = ALPHABET[(int) (time & 0x1FL)];
            time >>>= 5;
        }
        // 后 16 位编码 80 位密码学随机数
        byte[] rand = new byte[10];
        SECURE_RANDOM.nextBytes(rand);
        long high = ((rand[0] & 0xFFL) << 32)
                | ((rand[1] & 0xFFL) << 24)
                | ((rand[2] & 0xFFL) << 16)
                | ((rand[3] & 0xFFL) << 8)
                | (rand[4] & 0xFFL);
        long low = ((rand[5] & 0xFFL) << 32)
                | ((rand[6] & 0xFFL) << 24)
                | ((rand[7] & 0xFFL) << 16)
                | ((rand[8] & 0xFFL) << 8)
                | (rand[9] & 0xFFL);
        for (int i = 17; i >= 10; i--) {
            chars[i] = ALPHABET[(int) (high & 0x1FL)];
            high >>>= 5;
        }
        for (int i = 25; i >= 18; i--) {
            chars[i] = ALPHABET[(int) (low & 0x1FL)];
            low >>>= 5;
        }
        return new String(chars);
    }

    /**
     * 生成带业务前缀的 ID，例如 nextId("org") -> org_01...
     */
    public static String nextId(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return nextUlid();
        }
        String normalized = prefix.endsWith("_") ? prefix : prefix + "_";
        return normalized + nextUlid();
    }
}
