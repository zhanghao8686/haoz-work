package com.haoz.openwork.gateway.module.credential.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.module.credential.dao.GwMemberProviderCredentialDao;
import com.haoz.openwork.gateway.module.credential.domain.entity.GwMemberProviderCredentialEntity;
import com.haoz.openwork.gateway.module.credential.domain.vo.GwMemberCredentialVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 成员个人 OAuth 上游凭据服务：负责个人访问令牌的加密托管、状态校验、代理时按需解密与吊销。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class GwMemberProviderCredentialService {

    private final GwMemberProviderCredentialDao credentialDao;
    private final AesGcmCryptoService cryptoService;
    private final ObjectMapper objectMapper;

    /**
     * 绑定或更新成员的个人 OAuth 上游令牌（AES-256-GCM 加密入库）。
     */
    @Transactional(rollbackFor = Exception.class)
    public GwMemberCredentialVO saveMemberToken(
            String organizationId,
            String providerId,
            String userId,
            String accessToken,
            String refreshToken,
            LocalDateTime expiresAt) {
        if (!StringUtils.hasText(accessToken)) {
            throw DenApiException.badRequest("access_token_required", "个人 OAuth 访问令牌不能为空");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("accessToken", accessToken.trim());
        if (StringUtils.hasText(refreshToken)) {
            payload.put("refreshToken", refreshToken.trim());
        }
        String encrypted;
        try {
            encrypted = cryptoService.encrypt(objectMapper.writeValueAsString(payload));
        } catch (Exception ex) {
            throw DenApiException.badRequest("token_encrypt_failed", "个人令牌序列化失败");
        }
        String keyVersion = "v" + cryptoService.getCurrentVersion();
        LocalDateTime now = LocalDateTime.now();

        GwMemberProviderCredentialEntity existing = credentialDao.selectOne(
                new LambdaQueryWrapper<GwMemberProviderCredentialEntity>()
                        .eq(GwMemberProviderCredentialEntity::getOrganizationId, organizationId)
                        .eq(GwMemberProviderCredentialEntity::getProviderId, providerId)
                        .eq(GwMemberProviderCredentialEntity::getUserId, userId));
        if (existing != null) {
            existing.setTokenEnc(encrypted);
            existing.setKeyVersion(keyVersion);
            existing.setExpiresAt(expiresAt);
            existing.setStatus("active");
            existing.setUpdateTime(now);
            credentialDao.updateById(existing);
            return toVO(existing);
        }

        GwMemberProviderCredentialEntity entity = new GwMemberProviderCredentialEntity();
        entity.setId(UlidGenerator.nextId("gmc_"));
        entity.setOrganizationId(organizationId);
        entity.setProviderId(providerId);
        entity.setUserId(userId);
        entity.setCredentialSetId(UlidGenerator.nextId("gcs_"));
        entity.setTokenEnc(encrypted);
        entity.setKeyVersion(keyVersion);
        entity.setExpiresAt(expiresAt);
        entity.setStatus("active");
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        credentialDao.insert(entity);
        return toVO(entity);
    }

    /**
     * 查询成员当前有效的个人 OAuth 凭据记录。
     */
    public Optional<GwMemberProviderCredentialEntity> findActiveCredential(
            String organizationId, String providerId, String userId) {
        if (!StringUtils.hasText(userId)) {
            return Optional.empty();
        }
        GwMemberProviderCredentialEntity entity = credentialDao.selectOne(
                new LambdaQueryWrapper<GwMemberProviderCredentialEntity>()
                        .eq(GwMemberProviderCredentialEntity::getOrganizationId, organizationId)
                        .eq(GwMemberProviderCredentialEntity::getProviderId, providerId)
                        .eq(GwMemberProviderCredentialEntity::getUserId, userId)
                        .eq(GwMemberProviderCredentialEntity::getStatus, "active"));
        if (entity == null) {
            return Optional.empty();
        }
        if (entity.getExpiresAt() != null && entity.getExpiresAt().isBefore(LocalDateTime.now())) {
            return Optional.empty();
        }
        return Optional.of(entity);
    }

    /**
     * 在网关代理转发时按需解密成员个人 OAuth 访问令牌（仅保留在当次请求内存中）。
     */
    public String decryptAccessToken(String organizationId, String providerId, String userId) {
        GwMemberProviderCredentialEntity entity = findActiveCredential(organizationId, providerId, userId)
                .orElseThrow(() -> new DenApiException(403, "member_auth_required", "该模型提供商要求先完成个人 OAuth 授权后方可调用"));
        try {
            String rawJson = cryptoService.decrypt(entity.getTokenEnc());
            JsonNode node = objectMapper.readTree(rawJson);
            String token = node.path("accessToken").asText("");
            if (!StringUtils.hasText(token)) {
                throw new DenApiException(403, "member_auth_required", "个人 OAuth 凭据缺少有效访问令牌");
            }
            return token;
        } catch (DenApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new DenApiException(500, "member_token_decrypt_failed", "个人 OAuth 凭据解密失败");
        }
    }

    /**
     * 吊销成员在指定提供商下的个人 OAuth 凭据。
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeMemberToken(String organizationId, String providerId, String userId) {
        GwMemberProviderCredentialEntity entity = credentialDao.selectOne(
                new LambdaQueryWrapper<GwMemberProviderCredentialEntity>()
                        .eq(GwMemberProviderCredentialEntity::getOrganizationId, organizationId)
                        .eq(GwMemberProviderCredentialEntity::getProviderId, providerId)
                        .eq(GwMemberProviderCredentialEntity::getUserId, userId));
        if (entity != null) {
            entity.setStatus("revoked");
            entity.setUpdateTime(LocalDateTime.now());
            credentialDao.updateById(entity);
        }
    }

    /** 离职或停用组织时，个人上游授权与受控网关密钥同时失效。 */
    public void revokeAll(String org, String user) {
        credentialDao.update(null, new LambdaUpdateWrapper<GwMemberProviderCredentialEntity>()
                .eq(GwMemberProviderCredentialEntity::getOrganizationId, org)
                .eq(user != null, GwMemberProviderCredentialEntity::getUserId, user)
                .eq(GwMemberProviderCredentialEntity::getStatus, "active")
                .set(GwMemberProviderCredentialEntity::getStatus, "revoked")
                .set(GwMemberProviderCredentialEntity::getUpdateTime, LocalDateTime.now()));
    }

    private GwMemberCredentialVO toVO(GwMemberProviderCredentialEntity entity) {
        return GwMemberCredentialVO.builder()
                .id(entity.getId())
                .providerId(entity.getProviderId())
                .credentialSetId(entity.getCredentialSetId())
                .status(entity.getStatus())
                .expiresAt(entity.getExpiresAt())
                .build();
    }
}
