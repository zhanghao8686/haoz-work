package com.haoz.openwork.den.module.kb.controller;

import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.kb.service.KbTurnService;
import com.haoz.openwork.den.module.kb.service.KbTurnService.Owner;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 本人历史与引用，无全员浏览入口。 */
@RestController
@RequestMapping("/v1/kb/turns")
@RequiredArgsConstructor
public class DenKbTurnController {
    private final KbTurnService turns;

    /** 工作区及会话只限定本人访问范围，不接受请求自报用户和组织。 */
    @ModelAttribute("owner")
    public Owner owner(@RequestHeader(value = "X-Work-Contract", required = false) String contract,
                       @RequestParam(value = "workspaceId", required = false) String workspace,
                       @RequestParam(value = "sessionId", required = false) String session) {
        if (!"managed-v1".equals(contract)) throw new DenApiException(426, "client_upgrade_required", "请升级客户端");
        var login = DenRequestContextHolder.require();
        return new Owner(login.getOrganizationId(), login.getUserId(), workspace, session);
    }

    /** 支持按消息号查受理状态。 */
    @GetMapping
    public Object history(@ModelAttribute(value = "owner", binding = false) Owner owner,
                          @RequestParam(value = "cursor", required = false) String cursor,
                          @RequestParam(value = "pageSize", defaultValue = "15") String pageSize,
                          @RequestParam(value = "clientMessageId", required = false) String messageId) {
        if (!pageSize.matches("[1-9][0-9]?")) throw DenApiException.badRequest("invalid_cursor", "分页大小无效");
        return turns.history(owner, cursor, Integer.parseInt(pageSize), messageId);
    }

    /** 重开通过核验的本人轮次。 */
    @GetMapping("/{id}")
    public Object detail(@ModelAttribute(value = "owner", binding = false) Owner owner, @PathVariable("id") String id) {
        return turns.detail(owner, id);
    }

    /** 仅查看此条引用对应的段落。 */
    @GetMapping("/{id}/citations/{citationId}")
    public Object citation(@ModelAttribute(value = "owner", binding = false) Owner owner, @PathVariable("id") String id,
                           @PathVariable("citationId") String citationId) {
        return turns.citation(owner, id, citationId);
    }

    /** 停止未完成的受管请求。 */
    @PostMapping("/{id}/cancel")
    public Map<String, String> cancel(@ModelAttribute(value = "owner", binding = false) Owner owner, @PathVariable("id") String id) {
        return turns.cancel(owner, id);
    }

    /** 主动擦除本人内容。 */
    @DeleteMapping("/{id}")
    public void erase(@ModelAttribute(value = "owner", binding = false) Owner owner, @PathVariable("id") String id) {
        turns.erase(owner, id);
    }
}
