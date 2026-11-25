package com.yigongbao.module.order.controller;

import com.yigongbao.common.result.Result;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import org.springframework.validation.BindException;
import lombok.extern.slf4j.Slf4j;
import com.yigongbao.module.order.exception.InvalidReportFilterException;
import com.yigongbao.framework.annotation.RequirePermission;
import com.yigongbao.framework.annotation.RequireSign;
import com.yigongbao.module.order.dto.statistics.OrderReportQuery;
import com.yigongbao.module.order.service.OrderReportService;
import com.yigongbao.module.order.service.OrderReportService.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/order/statistics")
@RequiredArgsConstructor
public class OrderReportController {
    private static final List<ErrorCodeEnum> AUTH_ERRORS = List.of(
            ErrorCodeEnum.UNAUTHORIZED, ErrorCodeEnum.FORBIDDEN, ErrorCodeEnum.SIGN_PARAM_MISSING,
            ErrorCodeEnum.SIGN_TIMESTAMP_EXPIRED, ErrorCodeEnum.SIGN_NONCE_USED, ErrorCodeEnum.SIGN_INVALID);
    private final OrderReportService service;

    @RequireSign
    @RequirePermission("OrderStatistics")
    @GetMapping("/overview")
    public Result<Overview> overview(OrderReportQuery query) {
        return Result.success(service.overview(query));
    }

    @RequireSign
    @RequirePermission("OrderStatistics")
    @GetMapping("/trend")
    public Result<Map<String,List<Bucket>>> trend(OrderReportQuery query) {
        return Result.success(service.trend(query));
    }

    @RequireSign
    @RequirePermission("OrderStatistics")
    @GetMapping("/sources")
    public Result<Page<Group>> sources(OrderReportQuery query) {
        return Result.success(service.sources(query));
    }

    @RequireSign
    @RequirePermission("OrderStatistics")
    @GetMapping("/structure")
    public Result<Map<String,List<Distribution>>> structure(OrderReportQuery query) {
        return Result.success(service.structure(query));
    }

    @RequireSign
    @RequirePermission("OrderStatistics")
    @GetMapping("/items")
    public Result<Page<Group>> items(OrderReportQuery query) {
        return Result.success(service.items(query));
    }

    @RequireSign
    @RequirePermission("OrderStatistics")
    @GetMapping("/orders")
    public Result<Page<OrderRow>> orders(OrderReportQuery query) {
        return Result.success(service.orders(query));
    }

    @RequireSign
    @RequirePermission("OrderStatistics")
    @GetMapping("/options")
    public Result<List<Option>> options(OrderReportQuery query) {
        return Result.success(service.options(query));
    }

    // Local MVC handlers take precedence over the shared advice, including during model binding.
    @ExceptionHandler({BindException.class, InvalidReportFilterException.class})
    public Result<Void> invalidReportFilter() {
        return Result.error(ErrorCodeEnum.PARAM_ERROR, "报表筛选参数有误，请检查后重试");
    }

    @ExceptionHandler(BusinessException.class)
    public Result<Void> reportFailure(BusinessException failure) {
        Integer code = failure.getCode();
        for (ErrorCodeEnum known : AUTH_ERRORS) {
            if (known.getCode().equals(code)) return Result.error(known);
        }

        log.error("订单报表下游服务异常，code={}", code, failure);
        return Result.error(ErrorCodeEnum.SERVER_ERROR);
    }
}
