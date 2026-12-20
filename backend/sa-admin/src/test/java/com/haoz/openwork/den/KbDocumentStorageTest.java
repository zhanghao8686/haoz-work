package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.kb.domain.entity.KbDocumentEntity;
import com.haoz.openwork.den.module.kb.parser.KbDocumentParser;
import com.haoz.openwork.den.module.kb.store.KbDocumentStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证原件、定位清单与数据库摘要三方一致。
 * @author haoz
 * @date 2026-12-20
 */
class KbDocumentStorageTest {
    @TempDir Path root;
    private final KbDocumentParser parser = new KbDocumentParser();
    private final byte[] bytes = "城市,标准\n\nA,\"400\n元\"".getBytes(StandardCharsets.UTF_8);

    /** 新进程只能从卷和文档记录恢复，不能依赖内存状态。 */
    private KbDocumentStorage open() {
        return new KbDocumentStorage(root.toString(), parser, new ObjectMapper());
    }

    /** 使用与真实入库一致的文档定位字段。 */
    private KbDocumentEntity sample() {
        var doc = new KbDocumentEntity();
        doc.setOrganizationId("org_one");
        doc.setKbId(5L);
        doc.setFileExt("csv");
        doc.setFileName("费用.csv");
        doc.setFileSize((long) bytes.length);
        doc.setFileSha256(KbDocumentStorage.sha256(bytes));
        doc.setStatus("ready");
        return doc;
    }

    /** 先有原件后有清单，损坏任意一份都必须拒绝。 */
    @Test
    void restartRequiresMatchingManifestAndFile() throws Exception {
        var doc = sample();
        var storage = open();
        storage.save(doc, bytes);
        assertFalse(storage.available(doc));
        var parsed = storage.index(doc);
        assertEquals(1, parsed.size());
        assertTrue(parsed.get(0).getLocator().contains("第 3-3 行"));
        assertTrue(parsed.get(0).getContent().contains("400 元"));
        assertTrue(open().available(doc));
        Path file = root.resolve(doc.getStoragePath());
        Path manifest = Path.of(file + ".json");
        assertFalse(Files.readString(manifest).contains("400 元"));
        Files.delete(manifest);
        Files.writeString(manifest, "{}");
        assertFalse(storage.available(doc));
        assertFalse(open().available(doc));
        Files.delete(manifest);
        storage.index(doc);
        Files.delete(file);
        Files.write(file, new byte[bytes.length]);
        assertFalse(storage.available(doc));
        assertThrows(DenApiException.class, () -> storage.index(doc));
    }

    /** 缺卷、越界、链接和模拟写入冲突不泄露路径或留下半件。 */
    @Test
    void noFallbackOrSymlinkTraversal() throws Exception {
        var doc = sample();
        var missing = new KbDocumentStorage(root.resolve("missing").toString(), parser, new ObjectMapper());
        assertThrows(DenApiException.class, () -> missing.save(doc, bytes));
        assertFalse(Files.exists(root.resolve("missing")));
        var dir = Files.createDirectory(root.resolve("other"));
        var link = Files.createSymbolicLink(root.resolve("org_one"), dir);
        var error = assertThrows(DenApiException.class, () -> open().save(doc, bytes));
        assertFalse(error.getMessage().contains(root.toString()));
        Files.delete(link);
        open().save(doc, bytes);
        var file = root.resolve(doc.getStoragePath());
        Files.createDirectory(Path.of(file + ".json"));
        assertThrows(DenApiException.class, () -> open().index(doc));
        try (var list = Files.list(file.getParent())) {
            assertEquals(2, list.count());
        }
        doc.setKbId(6L);
        assertThrows(DenApiException.class, () -> open().index(doc));
        doc.setStoragePath("../outside");
        assertThrows(DenApiException.class, () -> open().index(doc));
    }

    /** 压缩比极高时必须先拒绝，不能进入 POI。 */
    @Test
    void rejectsExcessiveExpansion() throws Exception {
        var out = new java.io.ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("xl/workbook.xml"));
            for (int i = 0; i < 17; i++) zip.write(new byte[1024 * 1024]);
        }
        var error = assertThrows(DenApiException.class, () -> parser.parseAndChunk(
                "expanded.xlsx", out.toByteArray(), null, null, null));
        assertTrue(error.getMessage().contains("拆分"));
    }
}
