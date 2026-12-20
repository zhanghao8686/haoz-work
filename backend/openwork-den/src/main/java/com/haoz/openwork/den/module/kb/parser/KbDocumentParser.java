package com.haoz.openwork.den.module.kb.parser;

import com.haoz.openwork.common.exception.DenApiException;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 进程内多格式文档解析与结构感知分块器。
 * 支持 .md / .txt / .pdf / .docx，保留章节标题与 PDF 页码，支持自定义分隔符、分块大小与重叠字符数。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Component
public class KbDocumentParser {

    public static final Set<String> SUPPORTED_EXTS = Set.of("md", "txt", "pdf", "docx", "xlsx", "csv", "pptx");
    public static final int DEFAULT_CHUNK_SIZE = 500;
    public static final int DEFAULT_CHUNK_OVERLAP = 80;
    private static final int MAX_TABLE_ROWS_PER_CHUNK = 20;

    private static final Pattern MD_HEADING_PATTERN = Pattern.compile("^(#{1,6})\\s+(.+)$");

    /**
     * 解析原始文件字节并按指定参数执行结构感知分块。
     */
    public List<KbParsedChunk> parseAndChunk(
            String fileName,
            byte[] contentBytes,
            Integer chunkSizeParam,
            Integer chunkOverlapParam,
            String customSeparator) {
        String ext = extractExtension(fileName);
        KbFilePolicy.validate(fileName, ext, contentBytes);
        KbFilePolicy.checkOffice(ext, contentBytes);
        try {
            List<KbParsedChunk> chunks = parse(ext, contentBytes, chunkSizeParam, chunkOverlapParam, customSeparator);
            if (chunks.isEmpty()) throw KbFilePolicy.invalid();
            if (chunks.size() > KbFilePolicy.MAX_BLOCKS) throw KbFilePolicy.oversized();
            return chunks;
        } catch (DenApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw KbFilePolicy.invalid();
        }
    }

    /** 只处理校验过的原件，为每块保留可复现的局部位置。 */
    private List<KbParsedChunk> parse(String ext, byte[] contentBytes, Integer chunkSizeParam,
                                      Integer chunkOverlapParam, String customSeparator) {
        int chunkSize = normalizeChunkSize(chunkSizeParam);
        int chunkOverlap = normalizeChunkOverlap(chunkOverlapParam, chunkSize);
        String sep = normalizeSeparator(customSeparator);

        // Excel / CSV 走表头重复保真切分，直接返回分块列表
        if ("xlsx".equals(ext)) {
            return parseXlsxToChunks(contentBytes, chunkSize);
        }
        if ("csv".equals(ext)) {
            return parseCsvToChunks(contentBytes, chunkSize);
        }

        List<SectionUnit> units = switch (ext) {
            case "md" -> extractMarkdownUnits(KbFilePolicy.decode(contentBytes));
            case "txt" -> extractPlainTextUnits(KbFilePolicy.decode(contentBytes));
            case "pdf" -> extractPdfUnits(contentBytes);
            case "docx" -> extractDocxUnits(contentBytes);
            case "pptx" -> extractPptxUnits(contentBytes);
            default -> List.of();
        };

        List<KbParsedChunk> chunks = new ArrayList<>();
        int paragraph = 1;
        for (SectionUnit unit : units) {
            String text = unit.text();
            int pos = 0;
            int counted = 0;
            if (unit.pageNumber() != null) paragraph = 1;
            String page = unit.pageNumber() == null ? "" : "第 " + unit.pageNumber() + " 页 · ";
            int separatorAt = sep == null ? -1 : text.indexOf(sep);
            while (pos < text.length()) {
                if (pos == separatorAt) {
                    pos += sep.length();
                    separatorAt = text.indexOf(sep, pos);
                    continue;
                }
                int limit = separatorAt < 0 ? text.length() : separatorAt;
                int end = Math.min(limit, pos + chunkSize);
                if (end < limit) {
                    int boundary = findSentenceBoundary(text, pos + chunkSize / 2, end);
                    if (boundary > pos) end = boundary;
                    if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
                }
                int start = pos;
                while (start < end && Character.isWhitespace(text.charAt(start))) start++;
                if (start < end) {
                    while (counted < start) {
                        if (text.charAt(counted++) == '\n') paragraph++;
                    }
                    int last = paragraph;
                    String piece = text.substring(start, end).stripTrailing();
                    for (int i = 0; i < piece.length(); i++) if (piece.charAt(i) == '\n') last++;
                    String locator = page + "第 " + paragraph + (last == paragraph ? "" : "-" + last) + " 段";
                    if (chunks.size() >= KbFilePolicy.MAX_BLOCKS) throw KbFilePolicy.oversized();
                    chunks.add(KbParsedChunk.builder().chunkIndex(chunks.size()).sectionTitle(unit.sectionTitle())
                            .pageNumber(unit.pageNumber()).locator(locator).start(start)
                            .content(piece).charCount(piece.length()).build());
                }
                pos = end == limit ? end : Math.max(pos + 1, end - chunkOverlap);
                if (pos < text.length() && Character.isLowSurrogate(text.charAt(pos))) pos++;
            }
            for (; counted < text.length(); counted++) if (text.charAt(counted) == '\n') paragraph++;
            paragraph++;
        }
        return chunks;
    }

    /**
     * 提取小写文件后缀（不含点）。
     */
    public String extractExtension(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            return "";
        }
        return fileName.substring(fileName.lastIndexOf('.') + 1).trim().toLowerCase(Locale.ROOT);
    }

    private List<SectionUnit> extractMarkdownUnits(String raw) {
        String normalized = raw.replace("\r\n", "\n").replace("\r", "\n");
        List<SectionUnit> units = new ArrayList<>();
        String currentTitle = null;
        StringBuilder buf = new StringBuilder();

        for (String line : (Iterable<String>) normalized.lines()::iterator) {
            Matcher m = MD_HEADING_PATTERN.matcher(line.trim());
            if (m.matches()) {
                flushUnit(units, currentTitle, null, buf);
                currentTitle = truncateTitle(m.group(2).trim());
                buf.append(line.trim()).append('\n');
            } else {
                buf.append(line).append('\n');
            }
        }
        flushUnit(units, currentTitle, null, buf);
        return units;
    }

    private List<SectionUnit> extractPlainTextUnits(String raw) {
        String normalized = raw.replace("\r\n", "\n").replace("\r", "\n").trim();
        if (normalized.isEmpty()) {
            return List.of();
        }
        return List.of(new SectionUnit(null, null, normalized));
    }

    private List<SectionUnit> extractPdfUnits(byte[] bytes) {
        List<SectionUnit> units = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            int pages = doc.getNumberOfPages();
            if (doc.isEncrypted() || pages > 1000) throw KbFilePolicy.invalid();
            long expanded = 0;
            byte[] buffer = new byte[8192];
            PDFTextStripper stripper = new PDFTextStripper();
            for (int p = 1; p <= pages; p++) {
                try (var stream = doc.getPage(p - 1).getContents()) {
                    for (int read; (read = stream.read(buffer)) != -1;) {
                        expanded += read;
                        if (expanded > 64 * 1024 * 1024) throw KbFilePolicy.oversized();
                    }
                }
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String text = stripper.getText(doc);
                if (text != null && !text.trim().isEmpty()) {
                    String cleaned = text.replace("\r\n", "\n").replace("\r", "\n").trim();
                    String firstLine = firstNonBlankLine(cleaned);
                    units.add(new SectionUnit(truncateTitle(firstLine), p, cleaned));
                }
            }
        } catch (IOException ex) {
            throw KbFilePolicy.invalid();
        }
        return units;
    }

    private List<SectionUnit> extractDocxUnits(byte[] bytes) {
        List<SectionUnit> units = new ArrayList<>();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            String currentTitle = null;
            StringBuilder buf = new StringBuilder();
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph p) {
                    String text = p.getText();
                    if (text == null || text.trim().isEmpty()) {
                        continue;
                    }
                    String style = p.getStyle();
                    boolean isHeading = style != null && (style.toLowerCase(Locale.ROOT).contains("heading")
                            || style.contains("标题"));
                    if (isHeading) {
                        flushUnit(units, currentTitle, null, buf);
                        currentTitle = truncateTitle(text.trim());
                        buf.append(text.trim()).append("\n");
                    } else {
                        buf.append(text.trim()).append("\n");
                    }
                } else if (element instanceof XWPFTable table) {
                    List<List<String>> rows = new ArrayList<>();
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            cells.add(cleanTableCell(cell.getText()));
                        }
                        if (cells.stream().anyMatch(s -> !s.isEmpty())) {
                            rows.add(cells);
                        }
                    }
                    if (!rows.isEmpty()) {
                        buf.append(formatMarkdownTable(rows.get(0), rows.subList(1, rows.size()))).append("\n\n");
                    }
                }
            }
            flushUnit(units, currentTitle, null, buf);
        } catch (IOException ex) {
            throw KbFilePolicy.invalid();
        }
        return units;
    }

    /**
     * 解析 PowerPoint (.pptx)：按幻灯片页提取标题、文本框与表格，保留页码。
     */
    private List<SectionUnit> extractPptxUnits(byte[] bytes) {
        List<SectionUnit> units = new ArrayList<>();
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            List<XSLFSlide> slides = ppt.getSlides();
            for (int i = 0; i < slides.size(); i++) {
                XSLFSlide slide = slides.get(i);
                String slideTitle = truncateTitle(slide.getTitle());
                StringBuilder buf = new StringBuilder();
                for (XSLFShape shape : slide.getShapes()) {
                    if (shape instanceof XSLFTextShape textShape) {
                        String text = textShape.getText();
                        if (text != null && !text.trim().isEmpty()) {
                            if (slideTitle == null) {
                                slideTitle = truncateTitle(firstNonBlankLine(text));
                            }
                            buf.append(text.trim()).append("\n\n");
                        }
                    } else if (shape instanceof XSLFTable table) {
                        List<List<String>> rows = new ArrayList<>();
                        for (XSLFTableRow row : table.getRows()) {
                            List<String> cells = new ArrayList<>();
                            for (XSLFTableCell cell : row.getCells()) {
                                cells.add(cleanTableCell(cell.getText()));
                            }
                            if (cells.stream().anyMatch(s -> !s.isEmpty())) {
                                rows.add(cells);
                            }
                        }
                        if (!rows.isEmpty()) {
                            buf.append(formatMarkdownTable(rows.get(0), rows.subList(1, rows.size()))).append("\n\n");
                        }
                    }
                }
                flushUnit(units, slideTitle != null ? slideTitle : "第 " + (i + 1) + " 页", i + 1, buf);
            }
        } catch (IOException ex) {
            throw KbFilePolicy.invalid();
        }
        return units;
    }

    /**
     * 解析 Excel (.xlsx)：按 Sheet 保留首行表头，每块自动重复拼接表头并输出 Markdown 表格。
     */
    private List<KbParsedChunk> parseXlsxToChunks(byte[] bytes, int chunkSize) {
        List<KbParsedChunk> result = new ArrayList<>();
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            int chunkIdx = 0;
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                if (sheet == null) {
                    continue;
                }
                String sheetName = truncateTitle(sheet.getSheetName());
                List<List<String>> rows = new ArrayList<>();
                List<Integer> numbers = new ArrayList<>();
                int maxCols = 0;
                for (Row row : sheet) {
                    if (row == null || row.getLastCellNum() <= 0) {
                        continue;
                    }
                    if (row.getLastCellNum() > 512 || rows.size() >= 100000) throw KbFilePolicy.oversized();
                    List<String> cells = new ArrayList<>();
                    boolean hasText = false;
                    for (int c = 0; c < row.getLastCellNum(); c++) {
                        Cell cell = row.getCell(c);
                        String val = cleanTableCell(cell == null ? "" : formatter.formatCellValue(cell));
                        if (!val.isEmpty()) {
                            hasText = true;
                        }
                        cells.add(val);
                    }
                    if (hasText) {
                        maxCols = Math.max(maxCols, cells.size());
                        rows.add(cells);
                        numbers.add(row.getRowNum() + 1);
                    }
                }
                if (rows.isEmpty()) {
                    continue;
                }
                chunkIdx = appendTableChunks(result, chunkIdx, sheetName, rows, numbers, maxCols, chunkSize);
            }
        } catch (IOException ex) {
            throw KbFilePolicy.invalid();
        }
        return result;
    }

    /**
     * 解析 CSV (.csv)：UTF-8/GBK 容错，支持引号包裹逗号，按表头重复策略输出 Markdown 表格分块。
     */
    private List<KbParsedChunk> parseCsvToChunks(byte[] bytes, int chunkSize) {
        String text = KbFilePolicy.decode(bytes);
        List<List<String>> rows = new ArrayList<>();
        List<Integer> numbers = new ArrayList<>();
        int maxCols = 0;
        try (var csv = CSVFormat.RFC4180.parse(new java.io.StringReader(text))) {
            for (CSVRecord record : csv) {
                if (record.size() > 512 || rows.size() >= 100000) throw KbFilePolicy.oversized();
                List<String> cells = record.stream().map(this::cleanTableCell).toList();
                if (cells.stream().anyMatch(s -> !s.isEmpty())) {
                    maxCols = Math.max(maxCols, cells.size());
                    rows.add(cells);
                    numbers.add(Math.toIntExact(record.getRecordNumber()));
                }
            }
        } catch (IOException ex) {
            throw KbFilePolicy.invalid();
        }
        List<KbParsedChunk> result = new ArrayList<>();
        if (!rows.isEmpty()) {
            appendTableChunks(result, 0, "CSV 数据表", rows, numbers, maxCols, chunkSize);
        }
        return result;
    }

    private int appendTableChunks(
            List<KbParsedChunk> target,
            int startIdx,
            String sectionTitle,
            List<List<String>> rows,
            List<Integer> numbers,
            int maxCols,
            int chunkSize) {
        if ((long) maxCols * rows.size() > 1000000) throw KbFilePolicy.oversized();
        List<String> headers = padRow(rows.get(0), maxCols);
        String headerBlock = "### " + (sectionTitle != null ? sectionTitle : "表格") + "\n"
                + formatMarkdownRow(headers) + "\n"
                + formatMarkdownSeparator(maxCols);
        if (headerBlock.length() > 8192) throw KbFilePolicy.oversized();
        String table = sectionTitle + " · 第 1-" + maxCols + " 列 · 表头第 " + numbers.get(0) + " 行";

        if (rows.size() == 1) {
            target.add(KbParsedChunk.builder()
                    .chunkIndex(startIdx++)
                    .sectionTitle(sectionTitle)
                    .locator(table)
                    .content(headerBlock)
                    .charCount(headerBlock.length())
                    .build());
            return startIdx;
        }

        int effectiveLimit = Math.max(chunkSize, headerBlock.length() + 120);
        StringBuilder current = new StringBuilder(headerBlock);
        int rowsInChunk = 0;
        for (int i = 1; i < rows.size(); i++) {
            String rowLine = "\n" + formatMarkdownRow(padRow(rows.get(i), maxCols));
            if (rowsInChunk > 0 && (rowsInChunk >= MAX_TABLE_ROWS_PER_CHUNK || current.length() + rowLine.length() > effectiveLimit)) {
                String content = current.toString().trim();
                if (target.size() >= KbFilePolicy.MAX_BLOCKS) throw KbFilePolicy.oversized();
                target.add(KbParsedChunk.builder()
                        .chunkIndex(startIdx++)
                        .sectionTitle(sectionTitle)
                        .locator(table + " · 第 " + numbers.get(i - rowsInChunk) + "-" + numbers.get(i - 1) + " 行")
                        .content(content)
                        .charCount(content.length())
                        .build());
                current = new StringBuilder(headerBlock);
                rowsInChunk = 0;
            }
            current.append(rowLine);
            rowsInChunk++;
        }
        if (rowsInChunk > 0) {
            String content = current.toString().trim();
            target.add(KbParsedChunk.builder()
                    .chunkIndex(startIdx++)
                    .sectionTitle(sectionTitle)
                    .locator(table + " · 第 " + numbers.get(rows.size() - rowsInChunk) + "-" + numbers.get(rows.size() - 1) + " 行")
                    .content(content)
                    .charCount(content.length())
                    .build());
        }
        return startIdx;
    }

    private String formatMarkdownTable(List<String> headers, List<List<String>> dataRows) {
        int cols = headers.size();
        for (List<String> r : dataRows) {
            cols = Math.max(cols, r.size());
        }
        StringBuilder sb = new StringBuilder();
        sb.append(formatMarkdownRow(padRow(headers, cols))).append("\n");
        sb.append(formatMarkdownSeparator(cols));
        for (List<String> r : dataRows) {
            sb.append("\n").append(formatMarkdownRow(padRow(r, cols)));
        }
        return sb.toString();
    }

    private List<String> padRow(List<String> row, int cols) {
        List<String> padded = new ArrayList<>(cols);
        for (int i = 0; i < cols; i++) {
            padded.add(i < row.size() ? row.get(i) : "");
        }
        return padded;
    }

    private String formatMarkdownRow(List<String> cells) {
        return "| " + String.join(" | ", cells) + " |";
    }

    private String formatMarkdownSeparator(int cols) {
        StringBuilder sb = new StringBuilder("|");
        for (int i = 0; i < cols; i++) {
            sb.append(" --- |");
        }
        return sb.toString();
    }

    private String cleanTableCell(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("|", "\\|").replaceAll("\\s+", " ").trim();
    }

    private int findSentenceBoundary(String text, int minPos, int maxPos) {
        for (int i = maxPos; i >= minPos; i--) {
            char c = text.charAt(i - 1);
            if (c == '。' || c == '！' || c == '？' || c == '\n' || c == '.' || c == ';' || c == '；') {
                return i;
            }
        }
        return -1;
    }

    private void flushUnit(List<SectionUnit> units, String title, Integer page, StringBuilder buf) {
        String text = buf.toString().trim();
        if (!text.isEmpty()) {
            units.add(new SectionUnit(title, page, text));
        }
        buf.setLength(0);
    }

    private String firstNonBlankLine(String text) {
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (!t.isEmpty()) {
                return t;
            }
        }
        return null;
    }

    private String truncateTitle(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        String t = title.trim();
        return t.length() > 120 ? t.substring(0, 120) : t;
    }

    private int normalizeChunkSize(Integer size) {
        if (size == null) {
            return DEFAULT_CHUNK_SIZE;
        }
        return Math.max(100, Math.min(4000, size));
    }

    private int normalizeChunkOverlap(Integer overlap, int chunkSize) {
        int raw = overlap == null ? DEFAULT_CHUNK_OVERLAP : Math.max(0, Math.min(500, overlap));
        return Math.min(raw, chunkSize - 1);
    }

    private String normalizeSeparator(String sep) {
        if (sep == null || sep.isEmpty()) {
            return null;
        }
        return sep.replace("\\n", "\n").replace("\\t", "\t");
    }

    private record SectionUnit(String sectionTitle, Integer pageNumber, String text) {}
}
