package com.haoz.openwork.den.module.kb.parser;

import com.haoz.openwork.common.exception.DenApiException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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

    public static final Set<String> SUPPORTED_EXTS = Set.of("md", "txt", "pdf", "docx");
    public static final int DEFAULT_CHUNK_SIZE = 500;
    public static final int DEFAULT_CHUNK_OVERLAP = 80;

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
        if (contentBytes == null || contentBytes.length == 0) {
            throw DenApiException.badRequest("empty_file", "上传文件内容不能为空");
        }
        String ext = extractExtension(fileName);
        if (!SUPPORTED_EXTS.contains(ext)) {
            throw DenApiException.badRequest("unsupported_file_type", "仅支持 .md / .txt / .pdf / .docx 格式文件");
        }

        int chunkSize = normalizeChunkSize(chunkSizeParam);
        int chunkOverlap = normalizeChunkOverlap(chunkOverlapParam, chunkSize);
        String sep = normalizeSeparator(customSeparator);

        List<SectionUnit> units = switch (ext) {
            case "md" -> extractMarkdownUnits(new String(contentBytes, StandardCharsets.UTF_8));
            case "txt" -> extractPlainTextUnits(new String(contentBytes, StandardCharsets.UTF_8));
            case "pdf" -> extractPdfUnits(contentBytes);
            case "docx" -> extractDocxUnits(contentBytes);
            default -> List.of();
        };

        List<KbParsedChunk> chunks = new ArrayList<>();
        int idx = 0;
        for (SectionUnit unit : units) {
            List<String> pieces = splitText(unit.text(), chunkSize, chunkOverlap, sep);
            for (String piece : pieces) {
                String trimmed = piece.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                chunks.add(KbParsedChunk.builder()
                        .chunkIndex(idx++)
                        .sectionTitle(unit.sectionTitle())
                        .pageNumber(unit.pageNumber())
                        .content(trimmed)
                        .charCount(trimmed.length())
                        .build());
            }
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
        String[] lines = normalized.split("\n", -1);
        List<SectionUnit> units = new ArrayList<>();
        String currentTitle = null;
        StringBuilder buf = new StringBuilder();

        for (String line : lines) {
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
            PDFTextStripper stripper = new PDFTextStripper();
            for (int p = 1; p <= pages; p++) {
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
            throw DenApiException.badRequest("pdf_parse_failed", "PDF 解析失败：" + ex.getMessage());
        }
        return units;
    }

    private List<SectionUnit> extractDocxUnits(byte[] bytes) {
        List<SectionUnit> units = new ArrayList<>();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            String currentTitle = null;
            StringBuilder buf = new StringBuilder();
            for (XWPFParagraph p : doc.getParagraphs()) {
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
                    buf.append(text.trim()).append("\n\n");
                }
            }
            for (XWPFTable table : doc.getTables()) {
                StringBuilder tableBuf = new StringBuilder();
                for (XWPFTableRow row : table.getRows()) {
                    List<String> cells = new ArrayList<>();
                    for (XWPFTableCell cell : row.getTableCells()) {
                        cells.add(cell.getText() == null ? "" : cell.getText().replaceAll("\\s+", " ").trim());
                    }
                    tableBuf.append(String.join(" | ", cells)).append("\n");
                }
                if (!tableBuf.isEmpty()) {
                    buf.append(tableBuf).append("\n");
                }
            }
            flushUnit(units, currentTitle, null, buf);
        } catch (IOException ex) {
            throw DenApiException.badRequest("docx_parse_failed", "Word (.docx) 解析失败：" + ex.getMessage());
        }
        return units;
    }

    private List<String> splitText(String text, int chunkSize, int chunkOverlap, String separator) {
        String cleaned = text == null ? "" : text.trim();
        if (cleaned.isEmpty()) {
            return List.of();
        }
        if (cleaned.length() <= chunkSize && (separator == null || !cleaned.contains(separator))) {
            return List.of(cleaned);
        }

        // 先按自定义分隔符或双换行切出自然段，再合并/滑动切块
        String splitToken = separator != null ? separator : "\n\n";
        String[] rawSegments = cleaned.split(Pattern.quote(splitToken));

        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String seg : rawSegments) {
            String part = seg.trim();
            if (part.isEmpty()) {
                continue;
            }
            if (part.length() > chunkSize) {
                if (!current.isEmpty()) {
                    result.add(current.toString().trim());
                    current.setLength(0);
                }
                result.addAll(sliceLongSegment(part, chunkSize, chunkOverlap));
                continue;
            }
            int projected = current.isEmpty() ? part.length() : current.length() + 2 + part.length();
            if (projected <= chunkSize) {
                if (!current.isEmpty()) {
                    current.append("\n\n");
                }
                current.append(part);
            } else {
                String finished = current.toString().trim();
                result.add(finished);
                current.setLength(0);
                if (chunkOverlap > 0 && finished.length() > 0) {
                    int ov = Math.min(chunkOverlap, finished.length());
                    String tail = finished.substring(finished.length() - ov).trim();
                    if (!tail.isEmpty() && tail.length() + 2 + part.length() <= chunkSize) {
                        current.append(tail).append("\n\n");
                    }
                }
                current.append(part);
            }
        }
        if (!current.isEmpty()) {
            result.add(current.toString().trim());
        }
        return result;
    }

    private List<String> sliceLongSegment(String text, int chunkSize, int chunkOverlap) {
        List<String> slices = new ArrayList<>();
        int step = Math.max(1, chunkSize - chunkOverlap);
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + chunkSize);
            // 尽量在句号/换行边界断开
            if (end < text.length()) {
                int boundary = findSentenceBoundary(text, start + chunkSize / 2, end);
                if (boundary > start) {
                    end = boundary;
                }
            }
            slices.add(text.substring(start, end).trim());
            if (end >= text.length()) {
                break;
            }
            start = Math.max(start + 1, end - chunkOverlap);
            if (start >= text.length() || (end - start) < 1) {
                start += step;
            }
        }
        return slices;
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
