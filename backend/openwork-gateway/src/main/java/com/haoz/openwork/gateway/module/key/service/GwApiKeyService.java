package com.haoz.openwork.gateway.module.key.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.TokenHashUtil;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.api.GatewayKeyFacade;
import com.haoz.openwork.gateway.module.credential.service.GwMemberProviderCredentialService;
import com.haoz.openwork.gateway.module.key.dao.GwApiKeyDao;
import com.haoz.openwork.gateway.module.key.domain.entity.GwApiKeyEntity;
import com.haoz.openwork.gateway.module.key.domain.vo.GwIssuedKeyVO;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 成员受控网关密钥（ow_gw_*）签发、实时鉴权与撤权联动服务。
 * 数据库仅保存 SHA-256 哈希与前缀，Redis 缓存鉴权元数据并在吊销时立即清理。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class GwApiKeyService implements GatewayKeyFacade {

    public static final String CACHE_KEY_PREFIX = "gw:key:";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final GwApiKeyDao apiKeyDao;
    private final GwMemberProviderCredentialService credentials;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 为成员签发新的 ow_gw_* 网关密钥（明文仅此次返回，落库仅存哈希与前 12 位前缀）。
     */
    @Transactional(rollbackFor = Exception.class)
    public GwIssuedKeyVO issueKey(String organizationId, String userId, String providerId) {
        String rawKey = TokenHashUtil.generateToken("ow_gw_");
        String keyHash = TokenHashUtil.sha256Hex(rawKey);
        String keyPrefix = rawKey.substring(0, Math.min(12, rawKey.length()));

        GwApiKeyEntity entity = new GwApiKeyEntity();
        entity.setId(UlidGenerator.nextId("gwk_"));
        entity.setOrganizationId(organizationId);
        entity.setUserId(userId);
        entity.setProviderId(providerId);
        entity.setKeyPrefix(keyPrefix);
        entity.setKeyHash(keyHash);
        entity.setStatus("active");
        entity.setCreateTime(LocalDateTime.now());
        apiKeyDao.insert(entity);

        cacheKeyPrincipal(keyHash, new AuthenticatedKey(
                entity.getId(), entity.getOrganizationId(), entity.getUserId(), entity.getProviderId()));

        return GwIssuedKeyVO.builder()
                .id(entity.getId())
                .providerId(providerId)
                .apiKey(rawKey)
                .keyPrefix(keyPrefix)
                .build();
    }

    /**
     * 凭据是否有效只认数据库，迟到写入的缓存不能让旧密钥复活。
     */
    public AuthenticatedKey authenticateKey(String rawKey) {
        if (!StringUtils.hasText(rawKey) || !rawKey.startsWith("ow_gw_")) {
            throw DenApiException.unauthorized("无效的网关 API Key");
        }
        String keyHash = TokenHashUtil.sha256Hex(rawKey.trim());
        GwApiKeyEntity entity = apiKeyDao.selectOne(new LambdaQueryWrapper<GwApiKeyEntity>()
                .eq(GwApiKeyEntity::getKeyHash, keyHash));
        if (entity == null || !"active".equals(entity.getStatus())) {
            throw DenApiException.unauthorized("网关 API Key 不存在或已被吊销");
        }
        if (entity.getExpiresAt() != null && entity.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw DenApiException.unauthorized("网关 API Key 已过期");
        }

        AuthenticatedKey principal = new AuthenticatedKey(
                entity.getId(), entity.getOrganizationId(), entity.getUserId(), entity.getProviderId());
        return principal;
    }

    /**
     * 撤权联动：吊销指定组织下某成员的全部受控网关密钥，并立即清理 Redis 缓存。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int revokeKeysByMember(String organizationId, String userId) {
        credentials.revokeAll(organizationId, userId);
        List<GwApiKeyEntity> activeKeys = apiKeyDao.selectList(new LambdaQueryWrapper<GwApiKeyEntity>()
                .eq(GwApiKeyEntity::getOrganizationId, organizationId)
                .eq(GwApiKeyEntity::getUserId, userId)
                .eq(GwApiKeyEntity::getStatus, "active"));
        if (activeKeys.isEmpty()) {
            return 0;
        }
        int updated = apiKeyDao.update(null, new LambdaUpdateWrapper<GwApiKeyEntity>()
                .eq(GwApiKeyEntity::getOrganizationId, organizationId)
                .eq(GwApiKeyEntity::getUserId, userId)
                .eq(GwApiKeyEntity::getStatus, "active")
                .set(GwApiKeyEntity::getStatus, "revoked"));
        for (GwApiKeyEntity key : activeKeys) {
            clearCachedPrincipal(key.getKeyHash());
        }
        return updated;
    }

    /**
     * 组织停用联动：吊销组织下全部受控网关密钥并清理缓存。
     */
    @Transactional(rollbackFor = Exception.class)
    public int revokeKeysByOrganization(String organizationId) {
        credentials.revokeAll(organizationId, null);
        List<GwApiKeyEntity> activeKeys = apiKeyDao.selectList(new LambdaQueryWrapper<GwApiKeyEntity>()
                .eq(GwApiKeyEntity::getOrganizationId, organizationId)
                .eq(GwApiKeyEntity::getStatus, "active"));
        if (activeKeys.isEmpty()) {
            return 0;
        }
        int updated = apiKeyDao.update(null, new LambdaUpdateWrapper<GwApiKeyEntity>()
                .eq(GwApiKeyEntity::getOrganizationId, organizationId)
                .eq(GwApiKeyEntity::getStatus, "active")
                .set(GwApiKeyEntity::getStatus, "revoked"));
        for (GwApiKeyEntity key : activeKeys) {
            clearCachedPrincipal(key.getKeyHash());
        }
        return updated;
    }

    /** 缓存没有鉴权能力，缓存清理故障不得回滚数据库吊销。 */
    private void clearCachedPrincipal(String hash) {
        try { redisTemplate.delete(CACHE_KEY_PREFIX + hash); }
        catch (org.springframework.dao.DataAccessException ignored) { /* 旧摘要按原 TTL 到期。 */ }
    }

    private void cacheKeyPrincipal(String keyHash, AuthenticatedKey principal) {
        try {
            redisTemplate.opsForValue().set(CACHE_KEY_PREFIX + keyHash, objectMapper.writeValueAsString(principal), CACHE_TTL);
        } catch (Exception ignored) {
        }
    }

    public record AuthenticatedKey(String apiKeyId, String organizationId, String userId, String providerId) {}
}
