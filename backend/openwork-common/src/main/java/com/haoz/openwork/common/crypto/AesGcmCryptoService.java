package com.haoz.openwork.common.crypto;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AES-256-GCM 凭据加密服务，支持多版本主密钥配置与平滑轮换。
 * 密文格式：v{keyVersion}:{base64(iv)}:{base64(ciphertext+tag)}。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Component
public class AesGcmCryptoService {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String ENV_PREFIX = "OPENWORK_CRYPTO_MASTER_KEY_V";

    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<Integer, SecretKey> keyRing = new ConcurrentHashMap<>();
    private final TreeMap<Integer, SecretKey> turnKeys = new TreeMap<>();
    private final TreeMap<Integer, SecretKey> digestKeys = new TreeMap<>();
    private final int currentVersion;

    @Autowired
    public AesGcmCryptoService(Environment environment) {
        int latest = 0;
        for (int ver = 1; ver <= 10; ver++) {
            String turn = environment.getProperty("OPENWORK_CRYPTO_TURN_KEY_V" + ver);
            String digest = environment.getProperty("OPENWORK_CRYPTO_DIGEST_KEY_V" + ver);
            if (turn != null && !turn.isBlank()) turnKeys.put(ver, decodeKey(turn.trim(), ver));
            if (digest != null && !digest.isBlank()) digestKeys.put(ver, decodeKey(digest.trim(), ver));
            String raw = environment.getProperty(ENV_PREFIX + ver);
            if (raw != null && !raw.isBlank()) {
                keyRing.put(ver, decodeKey(raw.trim(), ver));
                latest = ver;
            }
        }
        if (turnKeys.values().stream().anyMatch(keyRing::containsValue)
                || digestKeys.values().stream().anyMatch(k -> turnKeys.containsValue(k) || keyRing.containsValue(k))) {
            throw new IllegalStateException("受管正文、防重与凭据必须使用独立密钥");
        }
        this.currentVersion = latest > 0 ? latest : 1;
    }

    /**
     * 供单元测试使用的多版本密钥环构造器。
     */
    public AesGcmCryptoService(Map<Integer, String> base64Keys, int currentVersion) {
        if (base64Keys == null || base64Keys.isEmpty()) {
            throw new IllegalArgumentException("主密钥环不能为空");
        }
        base64Keys.forEach((ver, b64) -> keyRing.put(ver, decodeKey(b64, ver)));
        if (!keyRing.containsKey(currentVersion)) {
            throw new IllegalArgumentException("当前主密钥版本不存在: v" + currentVersion);
        }
        this.currentVersion = currentVersion;
    }

    public int getCurrentVersion() {
        return currentVersion;
    }

    /**
     * 使用当前版本主密钥加密明文。
     */
    public String encrypt(String plaintext) {
        return encryptWithVersion(plaintext, currentVersion);
    }

    /**
     * 使用指定版本主密钥加密明文。
     */
    public String encryptWithVersion(String plaintext, int version) {
        if (plaintext == null) {
            return null;
        }
        return seal(plaintext, version, requireKey(version), null);
    }

    /** 业务域使用独立的密钥环及附加认证数据。 */
    private String seal(String plaintext, int version, SecretKey key, String binding) {
        try {
            byte[] iv = new byte[IV_BYTES];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            if (binding != null) cipher.updateAAD(binding.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return "v" + version + ":" + Base64.getEncoder().encodeToString(iv)
                    + ":" + Base64.getEncoder().encodeToString(encrypted);
        } catch (Exception e) {
            throw new IllegalStateException("凭据加密失败", e);
        }
    }

    /**
     * 读取密文中的版本号并用对应版本主密钥还原明文。
     */
    public String decrypt(String ciphertext) {
        return open(ciphertext, keyRing, null);
    }

    /** 只从指定用途的密钥环中取历史版本。 */
    private String open(String ciphertext, Map<Integer, SecretKey> keys, String binding) {
        if (ciphertext == null) {
            return null;
        }
        String[] parts = ciphertext.split(":");
        if (parts.length != 3 || !parts[0].startsWith("v")) {
            throw new IllegalArgumentException("非法密文格式");
        }
        int version;
        try {
            version = Integer.parseInt(parts[0].substring(1));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("非法密文版本号", e);
        }
        SecretKey key = keys.get(version);
        if (key == null) throw new IllegalStateException("缺少密文对应的密钥版本");
        try {
            byte[] iv = Base64.getDecoder().decode(parts[1]);
            byte[] cipherBytes = Base64.getDecoder().decode(parts[2]);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            if (binding != null) cipher.updateAAD(binding.getBytes(StandardCharsets.UTF_8));
            byte[] plain = cipher.doFinal(cipherBytes);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("凭据读取失败（密钥不匹配或密文已损坏）", e);
        }
    }

    /** 不允许复用凭据密钥兜底。 */
    public boolean turnKeysReady() {
        return !turnKeys.isEmpty() && !digestKeys.isEmpty();
    }

    /** 对话密文不可跨主体、跨轮次复制。 */
    public String encryptTurn(String binding, String text) {
        if (!turnKeysReady() || binding == null || binding.isBlank()) throw new IllegalStateException("缺少轮次密钥或身份");
        return seal(text, turnKeys.lastKey(), turnKeys.lastEntry().getValue(), "turn:" + binding);
    }

    /** 使用原始身份重新认证内容。 */
    public String decryptTurn(String binding, String ciphertext) {
        if (binding == null || binding.isBlank()) throw new IllegalStateException("缺少轮次身份");
        return open(ciphertext, turnKeys, "turn:" + binding);
    }

    /** 重试按原摘要版本比对；摘要本身不能还原员工问题。 */
    public String turnDigest(String canonical, String previous) {
        try {
            int version = previous == null ? digestKeys.lastKey() : Integer.parseInt(previous.substring(1, previous.indexOf(':')));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(digestKeys.get(version).getEncoded(), "HmacSHA256"));
            return "v" + version + ":" + Base64.getEncoder().encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("无法核对请求摘要");
        }
    }

    /**
     * 密钥轮换：以旧密钥版本读取，并以当前最新版本重新写回密文。
     */
    public String rotateToCurrentVersion(String ciphertext) {
        String plain = decrypt(ciphertext);
        return encrypt(plain);
    }

    private SecretKey requireKey(int version) {
        SecretKey key = keyRing.get(version);
        if (key == null) {
            throw new IllegalStateException("未配置主加密密钥环境变量 " + ENV_PREFIX + version);
        }
        return key;
    }

    private static SecretKey decodeKey(String base64Key, int version) {
        byte[] bytes = Base64.getDecoder().decode(base64Key);
        if (bytes.length != 32) {
            throw new IllegalArgumentException("主密钥 v" + version + " 必须为 32 字节（256 位）");
        }
        return new SecretKeySpec(bytes, "AES");
    }
}
