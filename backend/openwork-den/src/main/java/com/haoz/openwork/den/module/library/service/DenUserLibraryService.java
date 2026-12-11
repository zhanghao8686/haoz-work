package com.haoz.openwork.den.module.library.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.library.dao.DenUserLibraryItemDao;
import com.haoz.openwork.den.module.library.domain.entity.DenUserLibraryItemEntity;
import com.haoz.openwork.den.module.library.domain.form.DenLibraryItemSaveForm;
import com.haoz.openwork.den.module.library.domain.vo.DenLibraryItemVO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 员工个人资料库云端同步服务（按组织与员工严格隔离）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class DenUserLibraryService {

    private static final Set<String> VALID_TYPES = Set.of("prompt", "skill", "snippet", "config");

    private final DenUserLibraryItemDao libraryDao;
    private final ObjectMapper objectMapper;

    /**
     * 查询当前员工在指定组织下的全部资料库条目。
     */
    public List<DenLibraryItemVO> listMyLibrary(String orgId, String userId) {
        return libraryDao.selectList(new LambdaQueryWrapper<DenUserLibraryItemEntity>()
                        .eq(DenUserLibraryItemEntity::getOrganizationId, orgId)
                        .eq(DenUserLibraryItemEntity::getUserId, userId)
                        .orderByDesc(DenUserLibraryItemEntity::getUpdateTime))
                .stream()
                .map(this::toVO)
                .toList();
    }

    /**
     * 新增或更新当前员工的个人资料库条目。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenLibraryItemVO saveItem(String orgId, String userId, DenLibraryItemSaveForm form) {
        if (form == null || StringUtils.isBlank(form.getName())) {
            throw DenApiException.badRequest("invalid_library_item", "请填写资料库条目名称");
        }
        String type = StringUtils.isBlank(form.getItemType()) ? "prompt" : form.getItemType().trim().toLowerCase(Locale.ROOT);
        if (!VALID_TYPES.contains(type)) {
            throw DenApiException.badRequest("invalid_item_type", "条目类型仅支持 prompt/skill/snippet/config");
        }
        DenUserLibraryItemEntity entity = null;
        if (StringUtils.isNotBlank(form.getId())) {
            entity = libraryDao.selectOne(new LambdaQueryWrapper<DenUserLibraryItemEntity>()
                    .eq(DenUserLibraryItemEntity::getId, form.getId().trim())
                    .eq(DenUserLibraryItemEntity::getOrganizationId, orgId)
                    .eq(DenUserLibraryItemEntity::getUserId, userId));
            if (entity == null) {
                throw DenApiException.notFound("资料库条目不存在");
            }
        }
        boolean isNew = entity == null;
        if (isNew) {
            entity = new DenUserLibraryItemEntity();
            entity.setId(UlidGenerator.nextId("lib"));
            entity.setOrganizationId(orgId);
            entity.setUserId(userId);
        }
        entity.setItemType(type);
        entity.setName(form.getName().trim());
        entity.setContentJson(toJson(form.getContent() != null ? form.getContent() : Map.of()));
        entity.setUpdateTime(LocalDateTime.now());
        if (isNew) {
            libraryDao.insert(entity);
        } else {
            libraryDao.updateById(entity);
        }
        return toVO(entity);
    }

    /**
     * 删除当前员工的指定资料库条目（防跨用户越权删除）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteItem(String orgId, String userId, String itemId) {
        int deleted = libraryDao.delete(new LambdaQueryWrapper<DenUserLibraryItemEntity>()
                .eq(DenUserLibraryItemEntity::getId, itemId)
                .eq(DenUserLibraryItemEntity::getOrganizationId, orgId)
                .eq(DenUserLibraryItemEntity::getUserId, userId));
        if (deleted == 0) {
            throw DenApiException.notFound("资料库条目不存在");
        }
    }

    private DenLibraryItemVO toVO(DenUserLibraryItemEntity e) {
        return DenLibraryItemVO.builder()
                .id(e.getId())
                .itemType(e.getItemType())
                .name(e.getName())
                .content(parseMap(e.getContentJson()))
                .updateTime(e.getUpdateTime())
                .build();
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON 序列化失败", ex);
        }
    }

    private Map<String, Object> parseMap(String json) {
        if (StringUtils.isBlank(json)) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
