package com.yigongbao.module.backup.receipt;

import com.yigongbao.module.backup.common.enums.BackupErrorCode;

/** 备份凭证的幂等键或状态版本冲突，可稳定映射为 HTTP 409。 */
public final class ReceiptConflictException extends IllegalStateException {
    private final BackupErrorCode errorCode;

    public ReceiptConflictException(BackupErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public BackupErrorCode errorCode() {
        return errorCode;
    }
}
