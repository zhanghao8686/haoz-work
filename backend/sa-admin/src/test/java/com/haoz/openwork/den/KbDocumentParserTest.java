package com.haoz.openwork.den;

import com.haoz.openwork.den.module.kb.parser.KbDocumentParser;
import com.haoz.openwork.den.module.kb.parser.KbParsedChunk;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T2.1 文档解析器与结构感知分块单元测试（覆盖 MD / TXT / DOCX / PDF）。
 *
 * @author haoz
 * @date 2026-12-15
 */
class KbDocumentParserTest {

    private final KbDocumentParser parser = new KbDocumentParser();

    @Test
    void shouldParseMarkdownWithHeadingsAndCustomSeparator() {
        String md = """
                # 差旅报销制度
                一线城市住宿标准不超过 600 元每晚。
                ---
                二线城市住宿标准不超过 450 元每晚。

                ## 发票要求
                须开具增值税专用发票，抬头填公司全称。
                """;
        List<KbParsedChunk> chunks = parser.parseAndChunk(
                "travel.md", md.getBytes(StandardCharsets.UTF_8), 200, 20, "---");
        assertTrue(chunks.size() >= 2);
        assertEquals("差旅报销制度", chunks.get(0).getSectionTitle());
        assertTrue(chunks.stream().anyMatch(c -> "发票要求".equals(c.getSectionTitle()) && c.getContent().contains("增值税专用发票")));
    }

    @Test
    void shouldParseDocxParagraphsAndHeadings() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph h = doc.createParagraph();
            h.setStyle("Heading1");
            h.createRun().setText("Refund Policy");
            XWPFParagraph body = doc.createParagraph();
            body.createRun().setText("Completed refunds are deducted from monthly net sales amount.");
            doc.write(out);
        }
        List<KbParsedChunk> chunks = parser.parseAndChunk("refund.docx", out.toByteArray(), 300, 30, null);
        assertFalse(chunks.isEmpty());
        assertEquals("Refund Policy", chunks.get(0).getSectionTitle());
        assertTrue(chunks.get(0).getContent().contains("monthly net sales"));
    }

    @Test
    void shouldParsePdfWithPageNumbers() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument pdf = new PDDocument()) {
            PDPage page1 = new PDPage();
            pdf.addPage(page1);
            try (PDPageContentStream cs = new PDPageContentStream(pdf, page1)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText("Page One Net Sales Definition");
                cs.endText();
            }
            PDPage page2 = new PDPage();
            pdf.addPage(page2);
            try (PDPageContentStream cs = new PDPageContentStream(pdf, page2)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText("Page Two Refund Deduction Rule");
                cs.endText();
            }
            pdf.save(out);
        }
        List<KbParsedChunk> chunks = parser.parseAndChunk("policy.pdf", out.toByteArray(), 300, 30, null);
        assertEquals(2, chunks.size());
        assertEquals(1, chunks.get(0).getPageNumber());
        assertEquals(2, chunks.get(1).getPageNumber());
        assertTrue(chunks.get(1).getContent().contains("Refund Deduction"));
    }
}
