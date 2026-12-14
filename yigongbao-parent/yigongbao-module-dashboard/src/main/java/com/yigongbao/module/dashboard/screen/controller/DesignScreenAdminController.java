package com.yigongbao.module.dashboard.screen.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.yigongbao.common.enums.OperationTypeEnum;
import com.yigongbao.common.result.Result;
import com.yigongbao.framework.annotation.OperationLog;
import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.dto.NoticeAndVideoDTO;
import com.yigongbao.module.dashboard.screen.service.IDesignScreenAdminService;
import com.yigongbao.module.dashboard.screen.service.IDesignScreenService;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenAdminVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 设计信息大屏-后台维护控制器（部门工作安排、底部轮播、教学视频、运行参数）
 */
@Tag(name = "设计信息大屏-后台维护")
@RestController
@RequestMapping("/dashboard/design-screen/admin")
@RequiredArgsConstructor
public class DesignScreenAdminController {

    private final IDesignScreenAdminService adminService;
    private final IDesignScreenService screenService;

    // ==================== 部门工作安排 ====================

    @Operation(summary = "分页查询部门工作安排")
    @PostMapping("/schedule/page")
    public Result<IPage<DesignScreenAdminVO.Schedule>> pageSchedules(@RequestBody(required = false) NoticeAndVideoDTO.SchedulePageQuery query) {
        return Result.success(adminService.pageSchedules(query));
    }

    @Operation(summary = "新增部门工作安排")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.CREATE, operation = "新增部门工作安排")
    @PostMapping("/schedule/create")
    public Result<Long> createSchedule(@RequestBody @Valid NoticeAndVideoDTO.ScheduleSave dto) {
        return Result.success(adminService.createSchedule(dto));
    }

    @Operation(summary = "编辑部门工作安排")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "编辑部门工作安排")
    @PostMapping("/schedule/update")
    public Result<Void> updateSchedule(@RequestBody @Valid NoticeAndVideoDTO.ScheduleSave dto) {
        adminService.updateSchedule(dto);
        return Result.success();
    }

    @Operation(summary = "切换工作安排进度状态（待开始/进行中/已完成）")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "切换部门工作安排进度状态")
    @PostMapping("/schedule/task-status")
    public Result<Void> updateScheduleTaskStatus(@RequestBody @Valid NoticeAndVideoDTO.ScheduleTaskStatusRequest dto) {
        adminService.updateScheduleTaskStatus(dto.getId(), dto.getTaskStatus());
        return Result.success();
    }

    @Operation(summary = "启用/隐藏部门工作安排")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "切换部门工作安排显示状态")
    @PostMapping("/schedule/status")
    public Result<Void> updateScheduleStatus(@RequestBody @Valid DesignScreenDTO.StatusRequest dto) {
        adminService.updateScheduleStatus(dto.getId(), dto.getStatus());
        return Result.success();
    }

    @Operation(summary = "批量删除部门工作安排")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.DELETE, operation = "删除部门工作安排")
    @PostMapping("/schedule/delete")
    public Result<Void> deleteSchedules(@RequestBody @Valid DesignScreenDTO.IdsRequest dto) {
        adminService.deleteSchedules(dto.getIds());
        return Result.success();
    }

    // ==================== 底部轮播信息 ====================

    @Operation(summary = "分页查询底部轮播信息")
    @PostMapping("/notice/page")
    public Result<IPage<DesignScreenAdminVO.Notice>> pageNotices(@RequestBody(required = false) NoticeAndVideoDTO.NoticePageQuery query) {
        return Result.success(adminService.pageNotices(query));
    }

    @Operation(summary = "新增底部轮播信息")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.CREATE, operation = "新增底部轮播信息")
    @PostMapping("/notice/create")
    public Result<Long> createNotice(@RequestBody @Valid NoticeAndVideoDTO.NoticeSave dto) {
        return Result.success(adminService.createNotice(dto));
    }

    @Operation(summary = "编辑底部轮播信息")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "编辑底部轮播信息")
    @PostMapping("/notice/update")
    public Result<Void> updateNotice(@RequestBody @Valid NoticeAndVideoDTO.NoticeSave dto) {
        adminService.updateNotice(dto);
        return Result.success();
    }

    @Operation(summary = "上架/下架轮播信息")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "切换轮播信息状态")
    @PostMapping("/notice/status")
    public Result<Void> updateNoticeStatus(@RequestBody @Valid DesignScreenDTO.StatusRequest dto) {
        adminService.updateNoticeStatus(dto.getId(), dto.getStatus());
        return Result.success();
    }

    @Operation(summary = "批量删除底部轮播信息")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.DELETE, operation = "删除底部轮播信息")
    @PostMapping("/notice/delete")
    public Result<Void> deleteNotices(@RequestBody @Valid DesignScreenDTO.IdsRequest dto) {
        adminService.deleteNotices(dto.getIds());
        return Result.success();
    }

    // ==================== 教学视频投放 ====================

    @Operation(summary = "分页查询教学视频")
    @PostMapping("/video/page")
    public Result<IPage<DesignScreenAdminVO.Video>> pageVideos(@RequestBody(required = false) NoticeAndVideoDTO.VideoPageQuery query) {
        return Result.success(adminService.pageVideos(query));
    }

    @Operation(summary = "新增教学视频")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.CREATE, operation = "新增教学视频")
    @PostMapping("/video/create")
    public Result<Long> createVideo(@RequestBody @Valid NoticeAndVideoDTO.VideoSave dto) {
        return Result.success(adminService.createVideo(dto));
    }

    @Operation(summary = "编辑教学视频")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "编辑教学视频")
    @PostMapping("/video/update")
    public Result<Void> updateVideo(@RequestBody @Valid NoticeAndVideoDTO.VideoSave dto) {
        adminService.updateVideo(dto);
        return Result.success();
    }

    @Operation(summary = "启用/停用教学视频")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "切换教学视频投放状态")
    @PostMapping("/video/status")
    public Result<Void> updateVideoStatus(@RequestBody @Valid DesignScreenDTO.StatusRequest dto) {
        adminService.updateVideoStatus(dto.getId(), dto.getStatus());
        return Result.success();
    }

    @Operation(summary = "批量调整教学视频播放顺序")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "调整教学视频排序")
    @PostMapping("/video/sort")
    public Result<Void> updateVideoSort(@RequestBody @Valid List<DesignScreenDTO.VideoSortItem> items) {
        adminService.updateVideoSort(items);
        return Result.success();
    }

    @Operation(summary = "批量删除教学视频")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.DELETE, operation = "删除教学视频")
    @PostMapping("/video/delete")
    public Result<Void> deleteVideos(@RequestBody @Valid DesignScreenDTO.IdsRequest dto) {
        adminService.deleteVideos(dto.getIds());
        return Result.success();
    }

    // ==================== 大屏运行参数 ====================

    @Operation(summary = "获取设计大屏运行参数")
    @PostMapping("/config/get")
    public Result<DesignScreenAdminVO.Config> getConfig() {
        return Result.success(screenService.getConfig());
    }

    @Operation(summary = "更新设计大屏运行参数")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "更新设计大屏运行参数")
    @PostMapping("/config/update")
    public Result<DesignScreenAdminVO.Config> updateConfig(@RequestBody DesignScreenDTO.ConfigUpdate dto) {
        return Result.success(screenService.updateConfig(dto));
    }
}
