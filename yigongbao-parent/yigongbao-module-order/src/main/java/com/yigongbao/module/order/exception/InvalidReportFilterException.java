package com.yigongbao.module.order.exception;

import com.yigongbao.common.exception.BusinessException;

/** Identifies invalid report filters independently of error codes from downstream services. */
public class InvalidReportFilterException extends BusinessException {
    public InvalidReportFilterException(String message) {
        super(message);
    }
}
