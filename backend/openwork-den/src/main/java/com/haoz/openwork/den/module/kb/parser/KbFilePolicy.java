package com.haoz.openwork.den.module.kb.parser;

import com.haoz.openwork.common.exception.DenApiException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 预览和实际入库共用的文件边界；不信任浏览器 MIME 和压缩包声明长度。
 * @author haoz
 * @date 2026-12-20
 */
public final class KbFilePolicy {
    public static final int MAX_BYTES = 20 * 1024 * 1024;
    static final int MAX_BLOCKS = 50000;

    private KbFilePolicy() {}

    /** 落盘前检查文件名、长度、格式签名和文本编码。 */
    public static void validate(String name, String ext, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw DenApiException.badRequest("empty_file", "文件不能为空");
        }
        if (bytes.length > MAX_BYTES) {
            throw DenApiException.badRequest("file_too_large", "单文件不能超过 20 MiB");
        }
        if (name == null || name.length() > 255 || name.contains("/") || name.contains("\\")
                || name.chars().anyMatch(Character::isISOControl) || !KbDocumentParser.SUPPORTED_EXTS.contains(ext)) {
            throw DenApiException.badRequest("unsupported_file_type", "请检查文件名和格式，仅支持 PDF、DOCX、XLSX、PPTX、CSV、MD、TXT");
        }
        boolean pdf = new String(bytes, 0, Math.min(bytes.length, 5), StandardCharsets.US_ASCII).equals("%PDF-");
        boolean zip = bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4;
        if (pdf != "pdf".equals(ext) || zip != Set.of("docx", "xlsx", "pptx").contains(ext)) {
            throw invalid();
        }
        if (!pdf && !zip) {
            decode(bytes);
        }
    }

    /** 只接受可无损解码的文本，拒绝二进制伪装。 */
    static String decode(byte[] bytes) {
        for (Charset charset : List.of(StandardCharsets.UTF_8, Charset.forName("GB18030"))) {
            try {
                String text = charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                if (text.isBlank() || text.chars().anyMatch(c -> Character.isISOControl(c) && c != '\r' && c != '\n' && c != '\t')) {
                    throw invalid();
                }
                return text.startsWith("\uFEFF") ? text.substring(1) : text;
            } catch (CharacterCodingException ignored) {
                // 仅损坏编码尝试下一种字符集。
            }
        }
        throw invalid();
    }

    /** 在 POI 建对象前流式核对条目、类型与展开总量，拒绝宏和路径穿越。 */
    static void checkOffice(String ext, byte[] bytes) {
        String part = switch (ext) {
            case "docx" -> "word/document.xml";
            case "xlsx" -> "xl/workbook.xml";
            case "pptx" -> "ppt/presentation.xml";
            default -> null;
        };
        if (part == null) return;
        Set<String> names = new HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            byte[] buffer = new byte[8192];
            long total = 0;
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                String name = entry.getName();
                if (name.startsWith("/") || name.contains("../") || name.contains("\\") || name.endsWith("vbaProject.bin")
                        || !names.add(name) || names.size() > 2048) throw invalid();
                int size = 0;
                for (int read; (read = zip.read(buffer)) != -1;) {
                    size += read;
                    total += read;
                    if (size > 16 * 1024 * 1024 || total > 64 * 1024 * 1024) throw oversized();
                }
            }
            if (!names.contains(part) || !names.contains("[Content_Types].xml")) throw invalid();
        } catch (IOException | IllegalArgumentException ex) {
            throw invalid();
        }
    }

    /** 不外显解析器异常中的路径、文件内容或第三方信息。 */
    static DenApiException invalid() {
        return DenApiException.badRequest("invalid_document", "文件格式不符、已损坏或无可识别正文，请检查原件");
    }

    /** 限制高膨胀文件及不合理的分段参数。 */
    static DenApiException oversized() {
        return DenApiException.badRequest("document_too_complex", "文档展开或分段过多，请拆分后上传");
    }
}
