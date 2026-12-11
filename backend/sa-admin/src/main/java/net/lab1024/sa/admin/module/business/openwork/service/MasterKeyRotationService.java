package net.lab1024.sa.admin.module.business.openwork.service;

import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全库加密凭据在线主密钥轮换服务：将 Den 与 Gateway 各表中的旧版密文重加密为当前最新主密钥版本（vN）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class MasterKeyRotationService {

    private final AesGcmCryptoService cryptoService;
    private final JdbcTemplate jdbcTemplate;

    /**
     * 扫描并轮换 Den 与 Gateway 全部 6 张密文表到当前最新主密钥版本。
     */
    @Transactional(rollbackFor = Exception.class)
    public RotationResultVO rotateAllEncryptedSecrets() {
        int currentVersion = cryptoService.getCurrentVersion();
        String targetPrefix = "v" + currentVersion + ":";
        Map<String, Integer> rotatedByTable = new LinkedHashMap<>();

        rotatedByTable.put("den.den_managed_resource",
                rotateTable("den.den_managed_resource", "secret_enc", null, false, currentVersion, targetPrefix));
        rotatedByTable.put("den.den_mcp_connection",
                rotateTable("den.den_mcp_connection", "oauth_client_secret_enc", "key_version", false, currentVersion, targetPrefix));
        rotatedByTable.put("den.den_mcp_credential",
                rotateTable("den.den_mcp_credential", "credential_enc", "key_version", false, currentVersion, targetPrefix));
        rotatedByTable.put("den.den_sso_provider",
                rotateTable("den.den_sso_provider", "client_secret_enc", null, false, currentVersion, targetPrefix));
        rotatedByTable.put("gateway.gw_upstream_provider",
                rotateTable("gateway.gw_upstream_provider", "api_key_enc", "key_version", true, currentVersion, targetPrefix));
        rotatedByTable.put("gateway.gw_member_provider_credential",
                rotateTable("gateway.gw_member_provider_credential", "token_enc", "key_version", false, currentVersion, targetPrefix));

        int total = rotatedByTable.values().stream().mapToInt(Integer::intValue).sum();
        return RotationResultVO.builder()
                .targetKeyVersion("v" + currentVersion)
                .totalRotated(total)
                .rotatedByTable(rotatedByTable)
                .build();
    }

    private int rotateTable(
            String table,
            String encCol,
            String versionCol,
            boolean intVersion,
            int currentVersion,
            String targetPrefix) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, " + encCol + " AS enc_val FROM " + table + " WHERE " + encCol + " IS NOT NULL AND " + encCol + " <> ''");
        int rotated = 0;
        for (Map<String, Object> row : rows) {
            String id = String.valueOf(row.get("id"));
            String enc = row.get("enc_val") != null ? String.valueOf(row.get("enc_val")) : "";
            if (!StringUtils.hasText(enc) || enc.startsWith(targetPrefix)) {
                continue;
            }
            String reEncrypted = cryptoService.rotateToCurrentVersion(enc);
            if (versionCol == null) {
                jdbcTemplate.update(
                        "UPDATE " + table + " SET " + encCol + " = ?, update_time = CURRENT_TIMESTAMP WHERE id = ?",
                        reEncrypted, id);
            } else if (intVersion) {
                jdbcTemplate.update(
                        "UPDATE " + table + " SET " + encCol + " = ?, " + versionCol + " = ?, update_time = CURRENT_TIMESTAMP WHERE id = ?",
                        reEncrypted, currentVersion, id);
            } else {
                jdbcTemplate.update(
                        "UPDATE " + table + " SET " + encCol + " = ?, " + versionCol + " = ?, update_time = CURRENT_TIMESTAMP WHERE id = ?",
                        reEncrypted, "v" + currentVersion, id);
            }
            rotated++;
        }
        return rotated;
    }

    /**
     * 主密钥在线轮换执行报告。
     */
    @Data
    @Builder
    public static class RotationResultVO {

        /**
         * 目标最新主密钥版本号（如 v1/v2）
         */
        private String targetKeyVersion;

        /**
         * 本次累计完成重加密的记录条数
         */
        private int totalRotated;

        /**
         * 按表统计的重加密记录条数明细
         */
        private Map<String, Integer> rotatedByTable;
    }
}
