package com.haoz.openwork.den.module.kb.parser;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Objects;

/**
 * 文档解析与分块后的中间结构（用于纯内存预览与异步入库）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KbParsedChunk {

    private int chunkIndex;
    private String sectionTitle;
    private Integer pageNumber;
    /** 原件中的页段或表格范围，不采用人工编辑的标题。 */
    private String locator;
    /** 对应规范化原文单元内 UTF-16 起点。 */
    private int start;
    private String content;
    private int charCount;

    /** 检索与原文读取使用相同锚点；仅有相似文字或手填页码不能判定为原文。 */
    public static KbParsedChunk match(List<KbParsedChunk> blocks, int index, String content, Integer page) {
        if (index < 0 || index >= blocks.size()) return null;
        var block = blocks.get(index);
        return block.getContent().equals(content) && Objects.equals(block.getPageNumber(), page) ? block : null;
    }
}
