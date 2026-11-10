package com.yigongbao.module.backup.manifest;

import com.yigongbao.module.backup.common.enums.BackupErrorCode;

/** 清单资产关系无法解释或清单确认不一致时的业务异常。 */
public class ManifestResolutionException extends RuntimeException {
    private final BackupErrorCode errorCode;

    public ManifestResolutionException(String message) {
        this(BackupErrorCode.RELATION_BROKEN, message);
    }

    public ManifestResolutionException(BackupErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public BackupErrorCode errorCode() {
        return errorCode;
    }
}
