package com.yigongbao.module.backup.manifest.model;

/** 备份制品的文件完整性，与执行模式和制品状态正交。 */
public enum BackupCompleteness {
    COMPLETE,
    INCOMPLETE,
    NOT_APPLICABLE
}
