package com.haoz.openwork.gateway.module.route.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.module.route.dao.GwModelRouteDao;
import com.haoz.openwork.gateway.module.route.domain.entity.GwModelRouteEntity;
import com.haoz.openwork.gateway.module.route.domain.form.GwModelRouteForm;
import com.haoz.openwork.gateway.module.route.domain.vo.GwModelRouteVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 网关多上游主备 Fallback 路由管理服务。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class GwModelRouteService {

    private final GwModelRouteDao routeDao;

    /**
     * 覆盖保存指定模型别名的多上游主备路由列表。
     */
    @Transactional(rollbackFor = Exception.class)
    public List<GwModelRouteVO> replaceRoutes(String organizationId, String gatewayModelAlias, List<GwModelRouteForm> forms) {
        if (!StringUtils.hasText(organizationId) || !StringUtils.hasText(gatewayModelAlias)) {
            throw DenApiException.badRequest("invalid_args", "组织 ID 与模型别名不能为空");
        }
        String alias = gatewayModelAlias.trim();
        routeDao.delete(new LambdaQueryWrapper<GwModelRouteEntity>()
                .eq(GwModelRouteEntity::getOrganizationId, organizationId)
                .eq(GwModelRouteEntity::getGatewayModelAlias, alias));

        if (forms == null || forms.isEmpty()) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now();
        for (GwModelRouteForm form : forms) {
            if (form == null || !StringUtils.hasText(form.getProviderId()) || !StringUtils.hasText(form.getUpstreamModelId())) {
                continue;
            }
            GwModelRouteEntity entity = new GwModelRouteEntity();
            entity.setId(UlidGenerator.nextId("gmr_"));
            entity.setOrganizationId(organizationId);
            entity.setGatewayModelAlias(alias);
            entity.setProviderId(form.getProviderId().trim());
            entity.setUpstreamModelId(form.getUpstreamModelId().trim());
            entity.setPriority(form.getPriority() != null ? form.getPriority() : 20);
            entity.setTimeoutMs(form.getTimeoutMs() != null && form.getTimeoutMs() > 0 ? form.getTimeoutMs() : 30000);
            entity.setEnabled(form.getEnabled() == null || form.getEnabled());
            entity.setCreateTime(now);
            entity.setUpdateTime(now);
            routeDao.insert(entity);
        }
        return listRoutes(organizationId, alias);
    }

    /**
     * 查询指定模型别名的全部路由配置（按优先级升序）。
     */
    public List<GwModelRouteVO> listRoutes(String organizationId, String gatewayModelAlias) {
        return routeDao.selectList(new LambdaQueryWrapper<GwModelRouteEntity>()
                        .eq(GwModelRouteEntity::getOrganizationId, organizationId)
                        .eq(GwModelRouteEntity::getGatewayModelAlias, gatewayModelAlias)
                        .orderByAsc(GwModelRouteEntity::getPriority))
                .stream()
                .map(this::toVO)
                .toList();
    }

    /**
     * 查询指定模型别名下所有已启用的路由（供网关代理按优先级降级回退）。
     */
    public List<GwModelRouteEntity> listEnabledRoutes(String organizationId, String gatewayModelAlias) {
        return routeDao.selectList(new LambdaQueryWrapper<GwModelRouteEntity>()
                .eq(GwModelRouteEntity::getOrganizationId, organizationId)
                .eq(GwModelRouteEntity::getGatewayModelAlias, gatewayModelAlias)
                .apply("enabled = TRUE")
                .orderByAsc(GwModelRouteEntity::getPriority));
    }

    private GwModelRouteVO toVO(GwModelRouteEntity e) {
        return GwModelRouteVO.builder()
                .id(e.getId())
                .gatewayModelAlias(e.getGatewayModelAlias())
                .providerId(e.getProviderId())
                .upstreamModelId(e.getUpstreamModelId())
                .priority(e.getPriority())
                .timeoutMs(e.getTimeoutMs())
                .enabled(e.getEnabled())
                .build();
    }
}
