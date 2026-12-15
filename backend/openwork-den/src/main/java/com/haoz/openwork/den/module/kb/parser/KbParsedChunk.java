package com.haoz.openwork.den.module.kb.parser;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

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
    private String content;
    private int charCount;
}
