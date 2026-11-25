package com.yigongbao.module.order.controller;

import cn.dev33.satoken.exception.NotLoginException;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.order.exception.InvalidReportFilterException;
import com.yigongbao.framework.handler.GlobalExceptionHandler;
import com.yigongbao.module.order.service.OrderReportService;
import com.yigongbao.framework.annotation.RequireSign;
import com.yigongbao.framework.aspect.SignAspect;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import com.yigongbao.framework.annotation.RequirePermission;
import com.yigongbao.module.order.dto.statistics.OrderReportQuery;
import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OrderReportErrorResponseTest {
    private static final String PRIVATE_VALUE = "private-upstream-diagnostic";

    private MockMvc mvc(RuntimeException failure) {
        OrderReportService service = mock(OrderReportService.class, invocation -> { throw failure; });
        return MockMvcBuilders.standaloneSetup(new OrderReportController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"overview", "trend", "sources", "structure", "items", "orders", "options"})
    void rejectsMalformedDataBeforeServiceAndSuppressesInternalDetails(String endpoint) throws Exception {
        String path = "/order/statistics/" + endpoint;
        MockMvc report = mvc(new BusinessException(400, PRIVATE_VALUE));
        for (String field : new String[]{"startDate", "endDate", "cutoff", "pageNum", "pageSize", "includeTest", "excludeCancelled"}) {
            report.perform(get(path).param(field, PRIVATE_VALUE))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(ErrorCodeEnum.PARAM_ERROR.getCode()))
                    .andExpect(jsonPath("$.message").value("报表筛选参数有误，请检查后重试"));
        }
        report.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCodeEnum.SERVER_ERROR.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCodeEnum.SERVER_ERROR.getMessage()));
        mvc(new BusinessException(99999, PRIVATE_VALUE)).perform(get(path))
                .andExpect(jsonPath("$.code").value(ErrorCodeEnum.SERVER_ERROR.getCode()));
        mvc(new InvalidReportFilterException(PRIVATE_VALUE)).perform(get(path))
                .andExpect(jsonPath("$.code").value(ErrorCodeEnum.PARAM_ERROR.getCode()))
                .andExpect(jsonPath("$.message").value("报表筛选参数有误，请检查后重试"));
        mvc(new IllegalStateException(PRIVATE_VALUE)).perform(get(path))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value(500))
                .andExpect(content().string(not(containsString(PRIVATE_VALUE))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"overview", "trend", "sources", "structure", "items", "orders", "options"})
    void retainsCanonicalLoginAndPermissionResponses(String endpoint) throws Exception {
        String path = "/order/statistics/" + endpoint;
        var method = OrderReportController.class.getDeclaredMethod(endpoint, OrderReportQuery.class);
        assertThat(method.isAnnotationPresent(RequireSign.class)).isTrue();
        assertThat(method.getAnnotation(RequirePermission.class).value()).isEqualTo("OrderStatistics");
        for (ErrorCodeEnum code : new ErrorCodeEnum[]{ErrorCodeEnum.FORBIDDEN, ErrorCodeEnum.UNAUTHORIZED,
                ErrorCodeEnum.SIGN_PARAM_MISSING, ErrorCodeEnum.SIGN_TIMESTAMP_EXPIRED,
                ErrorCodeEnum.SIGN_NONCE_USED, ErrorCodeEnum.SIGN_INVALID}) {
            mvc(new BusinessException(code.getCode(), PRIVATE_VALUE)).perform(get(path))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code.getCode()))
                    .andExpect(jsonPath("$.message").value(code.getMessage()));
        }
        mvc(mock(NotLoginException.class)).perform(get(path))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(401));
    }

    @ParameterizedTest
    @ValueSource(strings = {"overview", "trend", "sources", "structure", "items", "orders", "options"})
    void signatureAspectRejectsUnsignedReportRequest(String endpoint) throws Exception {
        OrderReportController controller = new OrderReportController(mock(OrderReportService.class));
        AspectJProxyFactory factory = new AspectJProxyFactory(controller);
        factory.addAspect(new SignAspect(null));
        OrderReportController signedController = factory.getProxy();
        MockMvc signedMvc = MockMvcBuilders.standaloneSetup(signedController)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        signedMvc.perform(get("/order/statistics/" + endpoint))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCodeEnum.SIGN_PARAM_MISSING.getCode()))
                .andExpect(jsonPath("$.message").value(ErrorCodeEnum.SIGN_PARAM_MISSING.getMessage()));
    }
}
