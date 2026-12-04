package com.yigongbao.module.backup.restore;

import com.yigongbao.module.backup.common.enums.BackupErrorCode;

/** 恢复协议可预期失败，供控制器返回稳定的内部接口错误码。 */
public class RestoreProtocolException extends RuntimeException {
    private final BackupErrorCode errorCode;

    public RestoreProtocolException(BackupErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public BackupErrorCode errorCode() { return errorCode; }
}
