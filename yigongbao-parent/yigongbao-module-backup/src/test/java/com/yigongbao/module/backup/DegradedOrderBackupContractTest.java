package com.yigongbao.module.backup;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import org.yaml.snakeyaml.Yaml;

/** 跨端降级备份协议、恢复证据与可重入迁移的最终契约。 */
class DegradedOrderBackupContractTest {

    @Test
    void openApiKeepsDegradedBackupExplicitAndRestoreOnTheNormalProtocol() throws Exception {
        String api = Files.readString(Path.of("src/main/resources/openapi/backup-internal-v1.yaml"));

        Object parsed = new Yaml().load(api);
        assertThat(parsed).isInstanceOf(java.util.Map.class);

        assertThat(api).contains(
                "/internal/backup/v1/orders/{orderId}/manifest/degraded:",
                "/internal/backup/v1/orders/{orderId}/manifest/degraded/{revision}/confirm:",
                "仅供管理员显式降级备份使用；不会被严格备份、自动备份或失败重试调用。",
                "manifestSchemaVersion:",
                "backupCompleteness:",
                "relationshipStateHash:",
                "relationGaps:",
                "v2 备份关系缺口证据，仅用于关系状态校验，不生成上传目标。");
        assertThat(api).doesNotContain("/internal/restore/v1/degraded");
    }

    @Test
    void productionMigrationIncludesRepeatableDegradedBackupSchemaWithoutInventingHistoricalHashes() throws Exception {
        String name = "01_2026-10-27-backup-production-migration.sql";
        Path active = Path.of("../../update_deploy_sql", name);
        String sql = Files.readString(Files.isRegularFile(active) ? active : Path.of("../../migration_sql_bak/v1.0.2", name));

        assertThat(sql).contains(
                "来源脚本：2026-11-10-10-degraded-order-backup.sql",
                "information_schema.columns",
                "CALL add_degraded_online_column",
                "backup_completeness = 'COMPLETE'",
                "relation_gap_count = 0",
                "relationship_state_hash",
                "relation_gaps_json");
        assertThat(sql).doesNotContain("ADD COLUMN IF NOT EXISTS", "SET relationship_state_hash =");
    }

    @Test
    void accountHighWatermarkBelongsToAccountPageWithoutDuplicatePageKeys() throws Exception {
        String api = Files.readString(Path.of("src/main/resources/openapi/backup-internal-v1.yaml"));
        String pageData = api.substring(api.indexOf("    PageData:"), api.indexOf("    CandidatePageEnvelope:"));
        String accountPage = api.substring(api.indexOf("    AccountSyncPage:"), api.indexOf("    AccountSyncEnvelope:"));

        assertThat(count(pageData, "        highWatermark:")).isEqualTo(1);
        assertThat(pageData).contains("highWatermark: {$ref: '#/components/schemas/Cursor'}")
                .doesNotContain("required: [updateTime, id]");
        assertThat(accountPage).contains("highWatermark:", "required: [updateTime, id]", "Rfc3339Time");
    }

    private static int count(String value, String needle) {
        int count = 0;
        for (int index = value.indexOf(needle); index >= 0;
             index = value.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }
}
