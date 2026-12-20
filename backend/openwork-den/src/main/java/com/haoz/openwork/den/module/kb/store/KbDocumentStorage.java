package com.haoz.openwork.den.module.kb.store;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.kb.domain.entity.KbDocumentEntity;
import com.haoz.openwork.den.module.kb.parser.KbDocumentParser;
import com.haoz.openwork.den.module.kb.parser.KbFilePolicy;
import com.haoz.openwork.den.module.kb.parser.KbParsedChunk;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * 原件和定位清单只存入受控私有卷。卷根由部署预建，缺失时禁止创建替代目录。
 * @author haoz
 * @date 2026-12-20
 */
@Slf4j
@Component
public class KbDocumentStorage {
    private static final String VERSION = "kb-1";
    private final Path root;
    private final KbDocumentParser parser;
    private final ObjectMapper mapper;
    private final Map<Proof, String> proofs = new ConcurrentHashMap<>();

    /** 仅缓存成功复算的清单摘要，读取时仍核对两个文件的实际字节。 */
    private record Proof(String key, String hash, Integer size, Integer overlap, String separator) {}
    public record Block(String locator, String normalizedTextHash, int start, int end) {}
    public record Manifest(String parserVersion, String fileSha256, List<Block> blocks) {}

    /** 不配置卷时保留其他业务服务，所有原件操作拒绝。 */
    public KbDocumentStorage(@Value("${openwork.kb.storage-dir:}") String dir, KbDocumentParser parser, ObjectMapper mapper) {
        this.root = Path.of(dir).normalize();
        this.parser = parser;
        this.mapper = mapper;
    }

    /** 仅为新原件生成键，数据库回滚时清除本次写入。 */
    public void save(KbDocumentEntity doc, byte[] bytes) {
        if (doc.getStoragePath() != null || !sha256(bytes).equals(doc.getFileSha256())) throw unavailable();
        doc.setStoragePath(doc.getOrganizationId() + "/" + doc.getKbId() + "/" + UlidGenerator.nextId("kbf_") + "." + doc.getFileExt());
        Path file;
        try {
            file = resolve(doc, true);
            write(file, bytes);
        } catch (RuntimeException ex) {
            doc.setStoragePath(null);
            throw ex;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                /** 对提交状态未知的事务留件待人工核对，不误删已提交文件。 */
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) {
                        remove(manifestOf(file));
                        remove(file);
                    }
                }
            });
        }
    }

    /** 从已核对的原件生成分块和清单，重试不能覆盖另一份清单。 */
    public List<KbParsedChunk> index(KbDocumentEntity doc) {
        Path file = resolve(doc, false);
        var parsed = parse(doc, original(doc, file));
        Path sidecar = manifestOf(file);
        byte[] bytes = encode(doc, parsed);
        if (!Files.exists(sidecar, NOFOLLOW_LINKS)) write(sidecar, bytes);
        verify(doc, bytes, read(sidecar));
        return parsed;
    }

    /** 仅允许当前解析器能够复原、未被替换或篡改的文档对外可见。 */
    public boolean available(KbDocumentEntity doc) {
        if (doc == null || !"ready".equals(doc.getStatus()) || Boolean.TRUE.equals(doc.getDeletedFlag())) return false;
        try {
            Path file = resolve(doc, false);
            byte[] bytes = original(doc, file);
            byte[] json = read(manifestOf(file));
            if (!sha256(json).equals(proofs.get(proof(doc)))) verify(doc, encode(doc, parse(doc, bytes)), json);
            return true;
        } catch (DenApiException ex) {
            return false;
        }
    }

    /** 原文定位从原件复算，不采信分块编辑值或清单内的自报页码。 */
    public List<KbParsedChunk> source(KbDocumentEntity doc) {
        if (!"ready".equals(doc.getStatus()) || Boolean.TRUE.equals(doc.getDeletedFlag())) throw unavailable();
        Path file = resolve(doc, false);
        var parsed = parse(doc, original(doc, file));
        verify(doc, encode(doc, parsed), read(manifestOf(file)));
        return parsed;
    }

    /** 文件摘要与解析参数共同决定分段。 */
    private Proof proof(KbDocumentEntity doc) {
        return new Proof(doc.getStoragePath(), doc.getFileSha256(), doc.getChunkSize(), doc.getChunkOverlap(), doc.getChunkSeparator());
    }

    /** 清单不落正文，UTF-16 半开区间相对于规范化的页、章节或表格块。 */
    private byte[] encode(KbDocumentEntity doc, List<KbParsedChunk> chunks) {
        var blocks = chunks.stream().map(c -> new Block(c.getLocator(), sha256(c.getContent().getBytes(StandardCharsets.UTF_8)),
                c.getStart(), c.getStart() + c.getContent().length())).toList();
        try {
            return mapper.writeValueAsBytes(new Manifest(VERSION, doc.getFileSha256(), blocks));
        } catch (IOException ex) {
            throw unavailable();
        }
    }

    /** 原件与当前解析器生成的清单必须逐字节匹配。 */
    private void verify(KbDocumentEntity doc, byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) throw unavailable();
        if (proofs.size() >= 4096) proofs.clear();
        proofs.put(proof(doc), sha256(actual));
    }

    /** 使用文档自身的分段参数，不跟随后续库默认值。 */
    private List<KbParsedChunk> parse(KbDocumentEntity doc, byte[] bytes) {
        return parser.parseAndChunk(doc.getFileName(), bytes, doc.getChunkSize(), doc.getChunkOverlap(), doc.getChunkSeparator());
    }

    /** 校验组织、库、键名、扩展名并拒绝链接目录。 */
    private Path resolve(KbDocumentEntity doc, boolean create) {
        String org = doc.getOrganizationId();
        String key = doc.getStoragePath();
        if (org == null || !org.matches("[A-Za-z0-9_-]{1,128}") || doc.getKbId() == null || doc.getKbId() <= 0
                || !root.isAbsolute() || root.getParent() == null || !Files.isDirectory(root, NOFOLLOW_LINKS)
                || key == null || !key.startsWith(org + "/" + doc.getKbId() + "/")
                || !key.matches("[A-Za-z0-9_-]+/[0-9]+/kbf_[a-z0-9]{26}\\.[a-z0-9]+")
                || !parser.extractExtension(doc.getFileName()).equals(doc.getFileExt())
                || !key.endsWith("." + doc.getFileExt())) throw unavailable();
        try {
            Path dir = root.toRealPath();
            for (String part : List.of(org, doc.getKbId().toString())) {
                dir = dir.resolve(part);
                if (create && !Files.exists(dir, NOFOLLOW_LINKS)) {
                    try {
                        Files.createDirectory(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
                    } catch (FileAlreadyExistsException ignored) {
                        // 另一上传可同时创建目录，仍必须重新核对实际类型。
                    }
                }
                if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw unavailable();
            }
            return dir.resolve(Path.of(key).getFileName());
        } catch (IOException ex) {
            throw unavailable();
        }
    }

    /** 清单与原件同目录、同备份。 */
    private Path manifestOf(Path file) {
        return file.resolveSibling(file.getFileName() + ".json");
    }

    /** 内容、大小均核准后才可解析。 */
    private byte[] original(KbDocumentEntity doc, Path file) {
        byte[] bytes = read(file);
        if (doc.getFileSize() == null || bytes.length != doc.getFileSize() || !sha256(bytes).equals(doc.getFileSha256())) {
            throw unavailable();
        }
        return bytes;
    }

    /** 同目录暂存，刷盘并回读核对后再原子发布，不降级为普通复制。 */
    private void write(Path target, byte[] bytes) {
        Path temp = null;
        try {
            if (Files.exists(target, NOFOLLOW_LINKS)) throw unavailable();
            temp = Files.createTempFile(target.getParent(), ".upload-", ".part");
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            if (!Arrays.equals(bytes, read(temp))) throw unavailable();
            Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("r--------"));
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            temp = null;
        } catch (IOException | UnsupportedOperationException ex) {
            throw unavailable();
        } finally {
            if (temp != null) remove(temp);
        }
    }

    /** 读取长度有界，禁止跟随文件链接。 */
    private byte[] read(Path file) {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw unavailable();
        try (var stream = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            byte[] bytes = stream.readNBytes(KbFilePolicy.MAX_BYTES + 1);
            if (bytes.length == 0 || bytes.length > KbFilePolicy.MAX_BYTES) throw unavailable();
            return bytes;
        } catch (IOException ex) {
            throw unavailable();
        }
    }

    /** 清理失败告警不含真实目录。 */
    private void remove(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            log.warn("知识库未提交文件清理失败，请核对存储卷");
        }
    }

    /** 与既有库中 SHA-256 十六进制格式保持一致。 */
    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("摘要算法不可用", ex);
        }
    }

    /** 统一对外错误，不透露路径。 */
    private DenApiException unavailable() {
        return new DenApiException(503, "source_unavailable", "原件或定位信息不可用，请检查存储卷和文件完整性");
    }
}
