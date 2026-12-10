package com.yigongbao.module.dashboard.screen.controller;

import com.yigongbao.common.result.Result;
import com.yigongbao.module.dashboard.screen.service.IProductionScreenService;
import com.yigongbao.module.dashboard.screen.vo.ProductionScreenOverviewVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 生产信息大屏（生产监控中心）展示端控制器
 */
@Tag(name = "生产信息大屏-展示端")
@RestController
@RequestMapping("/dashboard/production-screen")
@RequiredArgsConstructor
public class ProductionScreenController {

    private final IProductionScreenService productionScreenService;

    @Operation(summary = "获取生产大屏实时聚合数据（免登录）")
    @PostMapping("/overview")
    public Result<ProductionScreenOverviewVO> overview(
            @RequestBody(required = false) ProductionScreenOverviewVO.OverviewQuery query) {
        return Result.success(productionScreenService.getOverview(query));
    }
}
