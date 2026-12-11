package com.haoz.openwork.den.module.library.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.den.module.auth.domain.vo.DenSimpleOkVO;
import com.haoz.openwork.den.module.library.domain.form.DenLibraryItemSaveForm;
import com.haoz.openwork.den.module.library.domain.vo.DenLibraryItemVO;
import com.haoz.openwork.den.module.library.service.DenUserLibraryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 员工个人资料库云端同步接口（/v1/me/library）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@RestController
@RequestMapping("/v1/me/library")
@RequiredArgsConstructor
public class DenUserLibraryController {

    private final DenUserLibraryService libraryService;

    /**
     * 查询当前员工的个人资料库条目（对齐客户端 plugins/skills/items 结构）。
     */
    @GetMapping
    public Map<String, Object> getMyLibrary() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        List<DenLibraryItemVO> items = libraryService.listMyLibrary(ctx.getOrganizationId(), ctx.getUserId());
        List<DenLibraryItemVO> skills = items.stream().filter(i -> "skill".equals(i.getItemType())).toList();
        return Map.of("items", items, "skills", skills, "plugins", List.of());
    }

    /**
     * 新增或更新当前员工的个人资料库条目。
     */
    @PostMapping
    public DenLibraryItemVO saveItem(@RequestBody DenLibraryItemSaveForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return libraryService.saveItem(ctx.getOrganizationId(), ctx.getUserId(), form);
    }

    /**
     * 删除当前员工的指定资料库条目。
     */
    @DeleteMapping("/{itemId}")
    public DenSimpleOkVO deleteItem(@PathVariable("itemId") String itemId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        libraryService.deleteItem(ctx.getOrganizationId(), ctx.getUserId(), itemId);
        return DenSimpleOkVO.builder().ok(true).success(true).message("已删除").build();
    }
}
