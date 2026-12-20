package com.haoz.openwork.den;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.kb.parser.KbDocumentParser;
import com.haoz.openwork.den.module.kb.parser.KbParsedChunk;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T2.1 文档解析器与结构感知分块单元测试（覆盖 MD / TXT / DOCX / PDF）。
 *
 * @author haoz
 * @date 2026-12-15
 */
class KbDocumentParserTest {

    private final KbDocumentParser parser = new KbDocumentParser();

    /** 错签名、损坏文本、穿越文件名和空白原件均不能发布。 */
    @Test
    void rejectsUntrustedFiles() {
        for (String file : List.of("bad.txt", "bad.csv", "bad.md", "bad.docx", "bad.pdf", "../bad.txt")) {
            assertThrows(DenApiException.class, () -> parser.parseAndChunk(file,
                    "PK\u0003\u0004\u0000".getBytes(StandardCharsets.UTF_8), null, null, null), file);
        }
        assertThrows(DenApiException.class, () -> parser.parseAndChunk("empty.md",
                "\n \t".getBytes(StandardCharsets.UTF_8), null, null, null));
        assertThrows(DenApiException.class, () -> parser.parseAndChunk("bad.csv",
                "a,b\n1,\"broken".getBytes(StandardCharsets.UTF_8), null, null, null));
    }

    /** 无重叠也不能漏掉中间一段，切分不拆开扩展字符。 */
    @Test
    void keepsEveryCharacterAndBoundsFileSize() {
        String text = "a".repeat(99) + "\uD840\uDC00" + "b".repeat(241);
        var chunks = parser.parseAndChunk("text.txt", text.getBytes(StandardCharsets.UTF_8), 100, 0, null);
        assertEquals(text, String.join("", chunks.stream().map(KbParsedChunk::getContent).toList()));
        assertTrue(chunks.stream().noneMatch(c -> Character.isHighSurrogate(c.getContent().charAt(c.getCharCount() - 1))));
        byte[] exact = new byte[20 * 1024 * 1024];
        java.util.Arrays.fill(exact, (byte) 'A');
        assertFalse(parser.parseAndChunk("limit.txt", exact, 4000, 0, null).isEmpty());
        assertThrows(DenApiException.class, () -> parser.parseAndChunk("over.txt",
                java.util.Arrays.copyOf(exact, exact.length + 1), 4000, 0, null));
    }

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
        assertTrue(chunks.get(0).getLocator().contains("段"));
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
        assertEquals("第 1-2 段", chunks.get(0).getLocator());
        assertTrue(chunks.get(0).getContent().contains("monthly net sales"));
    }

    @Test
    void shouldParsePdfWithPageNumbers() throws Exception {
        List<KbParsedChunk> chunks = parser.parseAndChunk("policy.pdf", twoPagePdf("Page Two Refund Deduction Rule"), 300, 30, null);
        assertEquals(2, chunks.size());
        assertEquals(1, chunks.get(0).getPageNumber());
        assertEquals(2, chunks.get(1).getPageNumber());
        assertTrue(chunks.get(1).getContent().contains("Refund Deduction"));
        assertTrue(chunks.get(1).getLocator().startsWith("第 2 页"));
    }

    /** 两页内容不同，供解析与引用回看共用。 */
    static byte[] twoPagePdf(String secondPage) throws Exception {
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
                cs.showText(secondPage);
                cs.endText();
            }
            pdf.save(out);
        }
        return out.toByteArray();
    }

    @Test
    void shouldParseXlsxRepeatingHeadersAcrossChunks() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("华东报价单");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("产品型号");
            header.createCell(1).setCellValue("标准价");
            for (int i = 1; i <= 25; i++) {
                Row r = sheet.createRow(i);
                r.createCell(0).setCellValue("A" + i + "-Pro");
                r.createCell(1).setCellValue(1000 + i * 100);
            }
            wb.write(out);
        }
        List<KbParsedChunk> chunks = parser.parseAndChunk("price.xlsx", out.toByteArray(), 400, 50, null);
        assertTrue(chunks.size() >= 2, "25 行表格应切出至少 2 块");
        for (KbParsedChunk c : chunks) {
            assertEquals("华东报价单", c.getSectionTitle());
            assertTrue(c.getLocator().startsWith("华东报价单 · 第 1-2 列"));
            assertTrue(c.getContent().contains("| 产品型号 | 标准价 |"), "每块都必须自动保留表头");
        }
    }

    @Test
    void shouldParseCsvWithQuotedFieldsAndHeaderPreservation() {
        String csv = "城市,员工上限,备注\n北京,600,\"一线城市,含税\"\n上海,600,一线城市\n";
        List<KbParsedChunk> chunks = parser.parseAndChunk("travel.csv", csv.getBytes(StandardCharsets.UTF_8), 300, 20, null);
        assertEquals(1, chunks.size());
        assertTrue(chunks.get(0).getContent().contains("| 城市 | 员工上限 | 备注 |"));
        assertTrue(chunks.get(0).getContent().contains("一线城市,含税"));
    }

    @Test
    void shouldParsePptxSlidesWithPageNumbers() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XMLSlideShow ppt = new XMLSlideShow()) {
            XSLFSlide s1 = ppt.createSlide();
            XSLFTextBox box1 = s1.createTextBox();
            box1.setText("Q4 销售政策\n华东区返点比例提升至 5%");
            XSLFSlide s2 = ppt.createSlide();
            XSLFTextBox box2 = s2.createTextBox();
            box2.setText("新客激励规则\n首单超 10 万元额外奖励");
            ppt.write(out);
        }
        List<KbParsedChunk> chunks = parser.parseAndChunk("sales.pptx", out.toByteArray(), 300, 20, null);
        assertEquals(2, chunks.size());
        assertEquals(1, chunks.get(0).getPageNumber());
        assertEquals(2, chunks.get(1).getPageNumber());
        assertTrue(chunks.get(1).getContent().contains("首单超 10 万元"));
        assertTrue(chunks.get(1).getLocator().startsWith("第 2 页"));
    }

    @Test
    void shouldConvertDocxTableToMarkdown() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFTable table = doc.createTable(2, 2);
            table.getRow(0).getCell(0).setText("职级");
            table.getRow(0).getCell(1).setText("住宿上限");
            table.getRow(1).getCell(0).setText("经理级");
            table.getRow(1).getCell(1).setText("800 元/晚");
            doc.write(out);
        }
        List<KbParsedChunk> chunks = parser.parseAndChunk("table.docx", out.toByteArray(), 300, 20, null);
        assertEquals(1, chunks.size());
        assertTrue(chunks.get(0).getContent().contains("| 职级 | 住宿上限 |"));
        assertTrue(chunks.get(0).getContent().contains("| 经理级 | 800 元/晚 |"));
    }
}
