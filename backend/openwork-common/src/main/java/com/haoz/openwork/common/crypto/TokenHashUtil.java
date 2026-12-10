package com.haoz.openwork.common.crypto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 令牌随机生成与 SHA-256 哈希工具（数据库仅保存令牌哈希，不存明文）。
 *
 * @author haoz
 * @date 2026-12-10
 */
public final class TokenHashUtil {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private TokenHashUtil() {
    }

    /**
     * 生成带前缀的 URL 安全随机令牌（默认 32 字节熵）。
     */
    public static String generateToken(String prefix) {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return (prefix == null || prefix.isEmpty()) ? body : prefix + body;
    }

    /**
     * 计算字符串的 64 位小写 SHA-256 十六进制摘要。
     */
    public static String sha256Hex(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("待哈希文本不能为空");
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            char[] out = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                out[i * 2] = HEX[v >>> 4];
                out[i * 2 + 1] = HEX[v & 0x0F];
            }
            return new String(out);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }
}
