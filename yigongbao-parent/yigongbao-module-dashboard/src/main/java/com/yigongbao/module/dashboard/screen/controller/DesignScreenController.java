package com.yigongbao.module.dashboard.screen.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.yigongbao.common.result.Result;
import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.service.IDesignScreenService;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenContentVO;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenOverviewVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 设计信息大屏展示端控制器
 */
@Tag(name = "设计信息大屏-展示端")
@RestController
@RequestMapping("/dashboard/design-screen")
@RequiredArgsConstructor
public class DesignScreenController {

    private final IDesignScreenService designScreenService;

    @Operation(summary = "获取大屏实时业务数据（高频轮询）")
    @PostMapping("/overview")
    public Result<DesignScreenOverviewVO> overview(@RequestBody(required = false) DesignScreenDTO.OverviewQuery query) {
        return Result.success(designScreenService.getOverview(query));
    }

    @Operation(summary = "获取大屏运营展示内容（出错表、底部轮播、教学视频）")
    @PostMapping("/content")
    public Result<DesignScreenContentVO> content(@RequestBody(required = false) DesignScreenDTO.ContentQuery query) {
        return Result.success(designScreenService.getContent(query));
    }

    @Operation(summary = "设计师在线心跳上报")
    @PostMapping("/heartbeat")
    public Result<Void> heartbeat() {
        designScreenService.heartbeat(StpUtil.getLoginIdAsLong());
        return Result.success();
    }
}
