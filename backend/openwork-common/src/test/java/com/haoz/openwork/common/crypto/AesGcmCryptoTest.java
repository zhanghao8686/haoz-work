package com.haoz.openwork.common.crypto;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AES-256-GCM 加解密、随机 IV 与多版本主密钥轮换单元测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
class AesGcmCryptoTest {

    private static String randomKeyB64() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    /** 轮次与凭据独立密钥，密文不能在不同主体间移植，轮换后仍可防重。 */
    @Test
    void bindsTurnContentAndSupportsRotation() {
        var env = new MockEnvironment().withProperty("OPENWORK_CRYPTO_MASTER_KEY_V1", randomKeyB64())
                .withProperty("OPENWORK_CRYPTO_TURN_KEY_V1", randomKeyB64())
                .withProperty("OPENWORK_CRYPTO_DIGEST_KEY_V1", randomKeyB64());
        var old = new AesGcmCryptoService(env);
        String encrypted = old.encryptTurn("org:member:turn", "q");
        String digest = old.turnDigest("q", null);
        var next = new AesGcmCryptoService(env.withProperty("OPENWORK_CRYPTO_TURN_KEY_V2", randomKeyB64())
                .withProperty("OPENWORK_CRYPTO_DIGEST_KEY_V2", randomKeyB64()));
        assertEquals("q", next.decryptTurn("org:member:turn", encrypted));
        assertThrows(IllegalStateException.class, () -> next.decryptTurn("org:other:turn", encrypted));
        assertThrows(IllegalStateException.class, () -> next.decrypt(encrypted));
        assertEquals(digest, next.turnDigest("q", digest));
        assertNotEquals(digest, next.turnDigest("q", null));
        assertTrue(next.encryptTurn("org:member:turn", "q").startsWith("v2:"));
    }

    @Test
    void shouldEncryptDecryptAndRotateAcrossVersions() {
        String keyV1 = randomKeyB64();
        String keyV2 = randomKeyB64();

        AesGcmCryptoService v1Service = new AesGcmCryptoService(Map.of(1, keyV1), 1);
        String cipherV1A = v1Service.encrypt("sk-upstream-secret-123");
        String cipherV1B = v1Service.encrypt("sk-upstream-secret-123");

        assertTrue(cipherV1A.startsWith("v1:"));
        assertNotEquals(cipherV1A, cipherV1B, "每次加密应使用不同随机 IV");
        assertEquals("sk-upstream-secret-123", v1Service.decrypt(cipherV1A));

        // 轮换到 v2：旧 v1 密文仍可正常读取，并可重新写回为 v2 密文
        AesGcmCryptoService v2Service = new AesGcmCryptoService(Map.of(1, keyV1, 2, keyV2), 2);
        assertEquals("sk-upstream-secret-123", v2Service.decrypt(cipherV1A));

        String rotated = v2Service.rotateToCurrentVersion(cipherV1A);
        assertTrue(rotated.startsWith("v2:"));
        assertEquals("sk-upstream-secret-123", v2Service.decrypt(rotated));

        // 篡改密文必须抛异常
        assertThrows(IllegalStateException.class, () -> v2Service.decrypt(rotated + "x"));
    }

    @Test
    void shouldGenerateStableSha256AndRandomTokens() {
        String token1 = TokenHashUtil.generateToken("ow_gw_");
        String token2 = TokenHashUtil.generateToken("ow_gw_");
        assertTrue(token1.startsWith("ow_gw_"));
        assertNotEquals(token1, token2);

        String hash = TokenHashUtil.sha256Hex(token1);
        assertEquals(64, hash.length());
        assertEquals(hash, TokenHashUtil.sha256Hex(token1));
    }
}
