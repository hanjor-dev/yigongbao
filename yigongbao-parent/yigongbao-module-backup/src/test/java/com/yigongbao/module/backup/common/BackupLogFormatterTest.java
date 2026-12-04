package com.yigongbao.module.backup.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BackupLogFormatterTest {
    @Test
    void formatsCoreBusinessValuesWithoutDumpingRawObjects() {
        assertThat(BackupLogFormatter.bytes(48_427_323L)).isEqualTo("46.18 MB（48427323 字节）");
        assertThat(BackupLogFormatter.duration(1250L)).isEqualTo("1.25 秒（1250 毫秒）");
        assertThat(BackupLogFormatter.shortHash("abcdef1234567890")).isEqualTo("abcdef123456");
        assertThat(BackupLogFormatter.status("ACTIVE")).isEqualTo("ACTIVE（有效）");
    }
}
