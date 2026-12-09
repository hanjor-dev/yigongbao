package com.yigongbao.module.dashboard.screen.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.yigongbao.common.enums.OperationTypeEnum;
import com.yigongbao.common.result.Result;
import com.yigongbao.framework.annotation.OperationLog;
import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.dto.ErrorRecordDTO;
import com.yigongbao.module.dashboard.screen.dto.NoticeAndVideoDTO;
import com.yigongbao.module.dashboard.screen.service.IDesignScreenAdminService;
import com.yigongbao.module.dashboard.screen.service.IDesignScreenService;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenAdminVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 设计信息大屏-后台维护控制器（出错台账、底部轮播、教学视频、运行参数）
 */
@Tag(name = "设计信息大屏-后台维护")
@RestController
@RequestMapping("/dashboard/design-screen/admin")
@RequiredArgsConstructor
public class DesignScreenAdminController {

    private final IDesignScreenAdminService adminService;
    private final IDesignScreenService screenService;

    // ==================== 出错信息台账 ====================

    @Operation(summary = "分页查询设计师出错信息")
    @PostMapping("/error-record/page")
    public Result<IPage<DesignScreenAdminVO.ErrorRecord>> pageErrorRecords(@RequestBody(required = false) ErrorRecordDTO.PageQuery query) {
        return Result.success(adminService.pageErrorRecords(query));
    }

    @Operation(summary = "新增设计师出错信息")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.CREATE, operation = "新增设计师出错信息")
    @PostMapping("/error-record/create")
    public Result<Long> createErrorRecord(@RequestBody @Valid ErrorRecordDTO.Save dto) {
        return Result.success(adminService.createErrorRecord(dto, StpUtil.getLoginIdAsLong(), resolveCurrentRealName()));
    }

    @Operation(summary = "编辑设计师出错信息")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "编辑设计师出错信息")
    @PostMapping("/error-record/update")
    public Result<Void> updateErrorRecord(@RequestBody @Valid ErrorRecordDTO.Save dto) {
        adminService.updateErrorRecord(dto, StpUtil.getLoginIdAsLong(), resolveCurrentRealName());
        return Result.success();
    }

    @Operation(summary = "批量删除设计师出错信息")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.DELETE, operation = "删除设计师出错信息")
    @PostMapping("/error-record/delete")
    public Result<Void> deleteErrorRecords(@RequestBody @Valid DesignScreenDTO.IdsRequest dto) {
        adminService.deleteErrorRecords(dto.getIds());
        return Result.success();
    }

    @Operation(summary = "根据订单号自动带出患者、设计师与项目信息")
    @PostMapping("/error-record/order-autofill")
    public Result<DesignScreenAdminVO.ErrorRecordAutofill> orderAutofill(@RequestBody @Valid DesignScreenDTO.OrderCodeRequest dto) {
        return Result.success(adminService.autofillByOrderCode(dto.getOrderCode()));
    }

    @Operation(summary = "下载出错信息Excel导入模板")
    @GetMapping("/error-record/template")
    public ResponseEntity<byte[]> downloadErrorRecordTemplate() {
        return buildExcelResponse(adminService.buildErrorRecordTemplate(), "设计师出错信息导入模板.xlsx");
    }

    @Operation(summary = "批量导入出错信息Excel")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.IMPORT, operation = "导入设计师出错信息Excel", logParams = false)
    @PostMapping(value = "/error-record/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<DesignScreenAdminVO.ImportResult> importErrorRecordsExcel(@RequestPart("file") MultipartFile file) {
        return Result.success(adminService.importErrorRecordsExcel(file, StpUtil.getLoginIdAsLong(), resolveCurrentRealName()));
    }

    @Operation(summary = "导出出错信息Excel")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.EXPORT, operation = "导出设计师出错信息Excel")
    @PostMapping("/error-record/export")
    public ResponseEntity<byte[]> exportErrorRecordsExcel(@RequestBody(required = false) ErrorRecordDTO.PageQuery query) {
        return buildExcelResponse(adminService.exportErrorRecordsExcel(query), "设计师出错信息.xlsx");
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
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "调整教学视频顺序")
    @PostMapping("/video/sort")
    public Result<Void> sortVideos(@RequestBody @Valid List<DesignScreenDTO.VideoSortItem> items) {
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

    // ==================== 运行参数配置 ====================

    @Operation(summary = "获取大屏运行参数配置")
    @PostMapping("/config/get")
    public Result<DesignScreenAdminVO.Config> getConfig() {
        return Result.success(screenService.getConfig());
    }

    @Operation(summary = "更新大屏运行参数配置")
    @OperationLog(module = "设计信息大屏", businessType = OperationTypeEnum.UPDATE, operation = "更新设计大屏运行配置")
    @PostMapping("/config/update")
    public Result<DesignScreenAdminVO.Config> updateConfig(@RequestBody @Valid DesignScreenDTO.ConfigUpdate dto) {
        return Result.success(screenService.updateConfig(dto));
    }

    private String resolveCurrentRealName() {
        try {
            Object realName = StpUtil.getSession().get("realName");
            if (realName != null && !realName.toString().isBlank()) {
                return realName.toString();
            }
            Object username = StpUtil.getSession().get("username");
            return username != null ? username.toString() : "管理员";
        } catch (Exception e) {
            return "管理员";
        }
    }

    private ResponseEntity<byte[]> buildExcelResponse(byte[] bytes, String filename) {
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replaceAll("\\+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }
}
