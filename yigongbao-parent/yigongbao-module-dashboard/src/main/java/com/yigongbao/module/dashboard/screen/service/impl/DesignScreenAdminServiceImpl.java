package com.yigongbao.module.dashboard.screen.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.dto.ErrorRecordDTO;
import com.yigongbao.module.dashboard.screen.dto.NoticeAndVideoDTO;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenErrorRecordEntity;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenNoticeEntity;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenVideoEntity;
import com.yigongbao.module.dashboard.screen.enums.ScreenNoticeCategoryEnum;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenErrorRecordMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenNoticeMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenQueryMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenVideoMapper;
import com.yigongbao.module.dashboard.screen.service.IDesignScreenAdminService;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenAdminVO;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 设计大屏后台维护服务实现（出错台账 + Excel、底部轮播、教学视频）
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DesignScreenAdminServiceImpl implements IDesignScreenAdminService {

    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATETIME_MIN_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static final String[] EXCEL_HEADERS = {
            "序号", "发生时间", "姓名", "项目", "订单号", "患者",
            "错误类型", "犯错情况描述", "错误等级", "扣分", "处理方式", "记录人", "影响评估"
    };

    private final DesignScreenErrorRecordMapper errorRecordMapper;
    private final DesignScreenNoticeMapper noticeMapper;
    private final DesignScreenVideoMapper videoMapper;
    private final OrderMainMapper orderMainMapper;
    private final DesignScreenQueryMapper queryMapper;

    // ==================== 出错信息台账 ====================

    @Override
    public IPage<DesignScreenAdminVO.ErrorRecord> pageErrorRecords(ErrorRecordDTO.PageQuery query) {
        ErrorRecordDTO.PageQuery req = query != null ? query : new ErrorRecordDTO.PageQuery();
        int current = req.getCurrent() != null && req.getCurrent() > 0 ? req.getCurrent() : 1;
        int size = req.getSize() != null && req.getSize() > 0 ? Math.min(req.getSize(), 200) : 20;
        return errorRecordMapper.selectPage(new Page<>(current, size), buildErrorFilterWrapper(req))
                .convert(this::toErrorVO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createErrorRecord(ErrorRecordDTO.Save dto, Long operatorId, String operatorName) {
        DesignScreenErrorRecordEntity entity = new DesignScreenErrorRecordEntity();
        applyErrorFields(entity, dto, operatorId, operatorName);
        errorRecordMapper.insert(entity);
        return entity.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateErrorRecord(ErrorRecordDTO.Save dto, Long operatorId, String operatorName) {
        if (dto.getId() == null) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "记录ID不能为空");
        }
        DesignScreenErrorRecordEntity existing = errorRecordMapper.selectById(dto.getId());
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND, "出错记录不存在");
        }
        applyErrorFields(existing, dto, operatorId, operatorName);
        errorRecordMapper.updateById(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteErrorRecords(List<Long> ids) {
        if (ids != null && !ids.isEmpty()) {
            errorRecordMapper.deleteBatchIds(ids);
        }
    }

    @Override
    public DesignScreenAdminVO.ErrorRecordAutofill autofillByOrderCode(String orderCode) {
        if (StrUtil.isBlank(orderCode)) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "订单号不能为空");
        }
        String trimmed = orderCode.trim();
        OrderMainEntity order = orderMainMapper.selectOne(new LambdaQueryWrapper<OrderMainEntity>()
                .and(w -> w.eq(OrderMainEntity::getOrderCode, trimmed)
                        .or().eq(OrderMainEntity::getPublicOrderCode, trimmed))
                .last("LIMIT 1"));
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND, "未找到对应订单: " + trimmed);
        }
        return DesignScreenAdminVO.ErrorRecordAutofill.builder()
                .orderId(order.getId())
                .orderCode(order.getOrderCode())
                .publicOrderCode(order.getPublicOrderCode())
                .patientName(order.getPatientName())
                .designerId(order.getDesignerId())
                .designerName(order.getDesignerName())
                .projectName(queryMapper.selectOrderProjectNames(order.getId()))
                .build();
    }

    @Override
    public byte[] buildErrorRecordTemplate() {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("设计师出错信息导入模板");
            writeHeaderRow(workbook, sheet);

            Row sample = sheet.createRow(1);
            String[] sampleValues = {
                    "1", "2026-12-01 09:12:00", "张三", "下颌骨重建", "ORD202612010001", "王某",
                    "模型偏移", "下颌骨重建模型左下缘与原始CT偏差1.8mm，超出0.5mm公差", "一般", "3",
                    "返工重做", "李主管", "已重做，未影响交付"
            };
            for (int i = 0; i < sampleValues.length; i++) {
                sample.createCell(i).setCellValue(sampleValues[i]);
            }
            for (int i = 0; i < EXCEL_HEADERS.length; i++) {
                sheet.setColumnWidth(i, (i == 7 || i == 10 || i == 12) ? 30 * 256 : 16 * 256);
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            log.error("生成出错信息导入模板失败", e);
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR, "生成导入模板失败");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DesignScreenAdminVO.ImportResult importErrorRecordsExcel(MultipartFile file, Long operatorId, String operatorName) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "请上传Excel文件");
        }
        int totalRows = 0;
        int successCount = 0;
        List<String> errors = new ArrayList<>();
        DataFormatter formatter = new DataFormatter();

        try (InputStream is = file.getInputStream(); Workbook workbook = WorkbookFactory.create(is)) {
            Sheet sheet = workbook.getSheetAt(0);
            int lastRowNum = sheet.getLastRowNum();
            for (int r = 1; r <= lastRowNum; r++) {
                Row row = sheet.getRow(r);
                if (row == null || isRowBlank(row, formatter)) {
                    continue;
                }
                totalRows++;
                int excelRowNo = r + 1;
                try {
                    LocalDateTime occurTime = parseDateTimeCell(row.getCell(1), formatter);
                    String designerName = getCellStr(row.getCell(2), formatter);
                    String projectName = getCellStr(row.getCell(3), formatter);
                    String orderCode = getCellStr(row.getCell(4), formatter);
                    String patientName = getCellStr(row.getCell(5), formatter);
                    String errorType = getCellStr(row.getCell(6), formatter);
                    String errorDesc = getCellStr(row.getCell(7), formatter);
                    String errorLevel = getCellStr(row.getCell(8), formatter);
                    BigDecimal deductPoints = parseDeductPoints(getCellStr(row.getCell(9), formatter));
                    String handleMethod = getCellStr(row.getCell(10), formatter);
                    String recorderName = getCellStr(row.getCell(11), formatter);
                    String impactAssessment = getCellStr(row.getCell(12), formatter);

                    if (occurTime == null) throw new IllegalArgumentException("发生时间格式不正确或为空");
                    if (StrUtil.isBlank(designerName)) throw new IllegalArgumentException("姓名不能为空");
                    if (StrUtil.isBlank(errorType)) throw new IllegalArgumentException("错误类型不能为空");
                    if (StrUtil.isBlank(errorDesc)) throw new IllegalArgumentException("犯错情况描述不能为空");
                    if (StrUtil.isBlank(errorLevel)) throw new IllegalArgumentException("错误等级不能为空");

                    DesignScreenErrorRecordEntity entity = new DesignScreenErrorRecordEntity();
                    entity.setOccurTime(occurTime);
                    entity.setOccurMonth(occurTime.format(MONTH_FMT));
                    entity.setDesignerName(designerName);
                    entity.setProjectName(projectName);
                    entity.setOrderCode(orderCode);
                    entity.setPatientName(patientName);
                    entity.setErrorType(errorType);
                    entity.setErrorDesc(errorDesc);
                    entity.setErrorLevel(errorLevel);
                    entity.setDeductPoints(deductPoints);
                    entity.setHandleMethod(handleMethod);
                    entity.setRecorderId(operatorId);
                    entity.setRecorderName(StrUtil.isNotBlank(recorderName) ? recorderName : StrUtil.blankToDefault(operatorName, "管理员"));
                    entity.setImpactAssessment(impactAssessment);
                    entity.setSortOrder(0);
                    entity.setVisibleOnScreen(1);

                    errorRecordMapper.insert(entity);
                    successCount++;
                } catch (Exception rowEx) {
                    errors.add("第 " + excelRowNo + " 行导入失败：" + rowEx.getMessage());
                }
            }
        } catch (BusinessException be) {
            throw be;
        } catch (Exception e) {
            log.error("导入出错信息Excel失败", e);
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "Excel文件解析失败，请使用标准模板");
        }

        return DesignScreenAdminVO.ImportResult.builder()
                .totalRows(totalRows)
                .successCount(successCount)
                .failCount(totalRows - successCount)
                .errors(errors)
                .build();
    }

    @Override
    public byte[] exportErrorRecordsExcel(ErrorRecordDTO.PageQuery query) {
        List<DesignScreenErrorRecordEntity> records = errorRecordMapper.selectList(
                buildErrorFilterWrapper(query != null ? query : new ErrorRecordDTO.PageQuery()));

        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("设计师出错信息");
            writeHeaderRow(workbook, sheet);

            for (int i = 0; i < records.size(); i++) {
                DesignScreenErrorRecordEntity r = records.get(i);
                Row row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(i + 1);
                row.createCell(1).setCellValue(r.getOccurTime() != null ? r.getOccurTime().format(DATETIME_FMT) : "");
                row.createCell(2).setCellValue(StrUtil.nullToEmpty(r.getDesignerName()));
                row.createCell(3).setCellValue(StrUtil.nullToEmpty(r.getProjectName()));
                row.createCell(4).setCellValue(StrUtil.nullToEmpty(r.getOrderCode()));
                row.createCell(5).setCellValue(StrUtil.nullToEmpty(r.getPatientName()));
                row.createCell(6).setCellValue(StrUtil.nullToEmpty(r.getErrorType()));
                row.createCell(7).setCellValue(StrUtil.nullToEmpty(r.getErrorDesc()));
                row.createCell(8).setCellValue(StrUtil.nullToEmpty(r.getErrorLevel()));
                row.createCell(9).setCellValue(r.getDeductPoints() != null ? r.getDeductPoints().abs().toPlainString() : "0");
                row.createCell(10).setCellValue(StrUtil.nullToEmpty(r.getHandleMethod()));
                row.createCell(11).setCellValue(StrUtil.nullToEmpty(r.getRecorderName()));
                row.createCell(12).setCellValue(StrUtil.nullToEmpty(r.getImpactAssessment()));
            }
            for (int i = 0; i < EXCEL_HEADERS.length; i++) {
                sheet.setColumnWidth(i, (i == 7 || i == 10 || i == 12) ? 30 * 256 : 16 * 256);
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            log.error("导出出错信息Excel失败", e);
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR, "导出Excel失败");
        }
    }

    // ==================== 底部轮播信息 ====================

    @Override
    public IPage<DesignScreenAdminVO.Notice> pageNotices(NoticeAndVideoDTO.NoticePageQuery query) {
        NoticeAndVideoDTO.NoticePageQuery req = query != null ? query : new NoticeAndVideoDTO.NoticePageQuery();
        int current = req.getCurrent() != null && req.getCurrent() > 0 ? req.getCurrent() : 1;
        int size = req.getSize() != null && req.getSize() > 0 ? Math.min(req.getSize(), 200) : 20;

        LambdaQueryWrapper<DesignScreenNoticeEntity> wrapper = new LambdaQueryWrapper<>();
        if (StrUtil.isNotBlank(req.getCategory())) {
            wrapper.eq(DesignScreenNoticeEntity::getCategory, req.getCategory().trim().toUpperCase());
        }
        if (req.getStatus() != null) {
            wrapper.eq(DesignScreenNoticeEntity::getStatus, req.getStatus());
        }
        if (StrUtil.isNotBlank(req.getKeyword())) {
            String kw = req.getKeyword().trim();
            wrapper.and(w -> w.like(DesignScreenNoticeEntity::getTitle, kw)
                    .or().like(DesignScreenNoticeEntity::getContent, kw));
        }
        wrapper.orderByDesc(DesignScreenNoticeEntity::getIsTop)
                .orderByAsc(DesignScreenNoticeEntity::getSortOrder)
                .orderByDesc(DesignScreenNoticeEntity::getCreateTime);

        return noticeMapper.selectPage(new Page<>(current, size), wrapper).convert(this::toNoticeVO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createNotice(NoticeAndVideoDTO.NoticeSave dto) {
        validateNotice(dto);
        DesignScreenNoticeEntity entity = new DesignScreenNoticeEntity();
        applyNoticeFields(entity, dto);
        noticeMapper.insert(entity);
        return entity.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateNotice(NoticeAndVideoDTO.NoticeSave dto) {
        if (dto.getId() == null) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "通知ID不能为空");
        }
        validateNotice(dto);
        DesignScreenNoticeEntity existing = noticeMapper.selectById(dto.getId());
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND, "轮播信息不存在");
        }
        applyNoticeFields(existing, dto);
        noticeMapper.updateById(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateNoticeStatus(Long id, Integer status) {
        DesignScreenNoticeEntity existing = noticeMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND, "轮播信息不存在");
        }
        existing.setStatus(status != null && status == 1 ? 1 : 0);
        noticeMapper.updateById(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteNotices(List<Long> ids) {
        if (ids != null && !ids.isEmpty()) {
            noticeMapper.deleteBatchIds(ids);
        }
    }

    // ==================== 教学视频投放 ====================

    @Override
    public IPage<DesignScreenAdminVO.Video> pageVideos(NoticeAndVideoDTO.VideoPageQuery query) {
        NoticeAndVideoDTO.VideoPageQuery req = query != null ? query : new NoticeAndVideoDTO.VideoPageQuery();
        int current = req.getCurrent() != null && req.getCurrent() > 0 ? req.getCurrent() : 1;
        int size = req.getSize() != null && req.getSize() > 0 ? Math.min(req.getSize(), 200) : 20;

        LambdaQueryWrapper<DesignScreenVideoEntity> wrapper = new LambdaQueryWrapper<>();
        if (req.getStatus() != null) {
            wrapper.eq(DesignScreenVideoEntity::getStatus, req.getStatus());
        }
        if (StrUtil.isNotBlank(req.getKeyword())) {
            String kw = req.getKeyword().trim();
            wrapper.and(w -> w.like(DesignScreenVideoEntity::getTitle, kw)
                    .or().like(DesignScreenVideoEntity::getDescription, kw));
        }
        wrapper.orderByAsc(DesignScreenVideoEntity::getSortOrder)
                .orderByAsc(DesignScreenVideoEntity::getId);

        return videoMapper.selectPage(new Page<>(current, size), wrapper).convert(this::toVideoVO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createVideo(NoticeAndVideoDTO.VideoSave dto) {
        DesignScreenVideoEntity entity = new DesignScreenVideoEntity();
        applyVideoFields(entity, dto);
        videoMapper.insert(entity);
        return entity.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateVideo(NoticeAndVideoDTO.VideoSave dto) {
        if (dto.getId() == null) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "视频ID不能为空");
        }
        DesignScreenVideoEntity existing = videoMapper.selectById(dto.getId());
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND, "教学视频不存在");
        }
        applyVideoFields(existing, dto);
        videoMapper.updateById(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateVideoStatus(Long id, Integer status) {
        DesignScreenVideoEntity existing = videoMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND, "教学视频不存在");
        }
        existing.setStatus(status != null && status == 1 ? 1 : 0);
        videoMapper.updateById(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateVideoSort(List<DesignScreenDTO.VideoSortItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        for (DesignScreenDTO.VideoSortItem item : items) {
            DesignScreenVideoEntity existing = videoMapper.selectById(item.getId());
            if (existing != null) {
                existing.setSortOrder(item.getSortOrder());
                videoMapper.updateById(existing);
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteVideos(List<Long> ids) {
        if (ids != null && !ids.isEmpty()) {
            videoMapper.deleteBatchIds(ids);
        }
    }

    // ==================== 内部工具方法 ====================

    private LambdaQueryWrapper<DesignScreenErrorRecordEntity> buildErrorFilterWrapper(ErrorRecordDTO.PageQuery req) {
        LambdaQueryWrapper<DesignScreenErrorRecordEntity> wrapper = new LambdaQueryWrapper<>();
        if (StrUtil.isNotBlank(req.getOccurMonth())) {
            wrapper.eq(DesignScreenErrorRecordEntity::getOccurMonth, req.getOccurMonth().trim());
        }
        if (StrUtil.isNotBlank(req.getDesignerName())) {
            wrapper.like(DesignScreenErrorRecordEntity::getDesignerName, req.getDesignerName().trim());
        }
        if (StrUtil.isNotBlank(req.getErrorType())) {
            wrapper.like(DesignScreenErrorRecordEntity::getErrorType, req.getErrorType().trim());
        }
        if (StrUtil.isNotBlank(req.getErrorLevel())) {
            wrapper.eq(DesignScreenErrorRecordEntity::getErrorLevel, req.getErrorLevel().trim());
        }
        if (req.getVisibleOnScreen() != null) {
            wrapper.eq(DesignScreenErrorRecordEntity::getVisibleOnScreen, req.getVisibleOnScreen());
        }
        if (StrUtil.isNotBlank(req.getKeyword())) {
            String kw = req.getKeyword().trim();
            wrapper.and(w -> w.like(DesignScreenErrorRecordEntity::getOrderCode, kw)
                    .or().like(DesignScreenErrorRecordEntity::getPatientName, kw)
                    .or().like(DesignScreenErrorRecordEntity::getProjectName, kw)
                    .or().like(DesignScreenErrorRecordEntity::getErrorDesc, kw));
        }
        wrapper.orderByAsc(DesignScreenErrorRecordEntity::getSortOrder)
                .orderByDesc(DesignScreenErrorRecordEntity::getOccurTime)
                .orderByDesc(DesignScreenErrorRecordEntity::getId);
        return wrapper;
    }

    private void applyErrorFields(DesignScreenErrorRecordEntity entity,
                                  ErrorRecordDTO.Save dto,
                                  Long operatorId,
                                  String operatorName) {
        entity.setOccurTime(dto.getOccurTime());
        entity.setOccurMonth(dto.getOccurTime().format(MONTH_FMT));
        entity.setDesignerId(dto.getDesignerId());
        entity.setDesignerName(dto.getDesignerName().trim());
        entity.setOrderId(dto.getOrderId());
        entity.setOrderCode(StrUtil.trim(dto.getOrderCode()));
        entity.setProjectId(dto.getProjectId());
        entity.setProjectName(StrUtil.trim(dto.getProjectName()));
        entity.setPatientName(StrUtil.trim(dto.getPatientName()));
        entity.setErrorType(dto.getErrorType().trim());
        entity.setErrorDesc(dto.getErrorDesc().trim());
        entity.setErrorLevel(dto.getErrorLevel().trim());
        BigDecimal pts = dto.getDeductPoints() != null ? dto.getDeductPoints().abs() : BigDecimal.ZERO;
        entity.setDeductPoints(pts.setScale(2, RoundingMode.HALF_UP));
        entity.setHandleMethod(StrUtil.trim(dto.getHandleMethod()));
        entity.setRecorderId(dto.getRecorderId() != null ? dto.getRecorderId() : operatorId);
        entity.setRecorderName(StrUtil.isNotBlank(dto.getRecorderName())
                ? dto.getRecorderName().trim()
                : StrUtil.blankToDefault(operatorName, "管理员"));
        entity.setImpactAssessment(StrUtil.trim(dto.getImpactAssessment()));
        entity.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);
        entity.setVisibleOnScreen(dto.getVisibleOnScreen() != null ? dto.getVisibleOnScreen() : 1);
    }

    private void validateNotice(NoticeAndVideoDTO.NoticeSave dto) {
        if (!ScreenNoticeCategoryEnum.isValid(dto.getCategory())) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "不支持的信息分类: " + dto.getCategory());
        }
        if (dto.getStartTime() != null && dto.getEndTime() != null && dto.getEndTime().isBefore(dto.getStartTime())) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "生效结束时间不能早于开始时间");
        }
    }

    private void applyNoticeFields(DesignScreenNoticeEntity entity, NoticeAndVideoDTO.NoticeSave dto) {
        entity.setCategory(dto.getCategory().trim().toUpperCase());
        entity.setTitle(dto.getTitle().trim());
        entity.setContent(dto.getContent().trim());
        entity.setIsTop(dto.getIsTop() != null && dto.getIsTop() == 1 ? 1 : 0);
        entity.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);
        entity.setStartTime(dto.getStartTime());
        entity.setEndTime(dto.getEndTime());
        entity.setStatus(dto.getStatus() != null ? dto.getStatus() : 1);
    }

    private void applyVideoFields(DesignScreenVideoEntity entity, NoticeAndVideoDTO.VideoSave dto) {
        entity.setTitle(dto.getTitle().trim());
        entity.setDescription(StrUtil.trim(dto.getDescription()));
        entity.setSourceType(dto.getSourceType() != null ? dto.getSourceType() : 1);
        entity.setFileId(StrUtil.trim(dto.getFileId()));
        entity.setVideoUrl(dto.getVideoUrl().trim());
        entity.setCoverUrl(StrUtil.trim(dto.getCoverUrl()));
        entity.setDurationSeconds(dto.getDurationSeconds());
        entity.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);
        entity.setStatus(dto.getStatus() != null ? dto.getStatus() : 1);
    }

    private DesignScreenAdminVO.ErrorRecord toErrorVO(DesignScreenErrorRecordEntity entity) {
        DesignScreenAdminVO.ErrorRecord vo = new DesignScreenAdminVO.ErrorRecord();
        BeanUtils.copyProperties(entity, vo);
        return vo;
    }

    private DesignScreenAdminVO.Notice toNoticeVO(DesignScreenNoticeEntity entity) {
        DesignScreenAdminVO.Notice vo = new DesignScreenAdminVO.Notice();
        BeanUtils.copyProperties(entity, vo);
        vo.setCategoryName(ScreenNoticeCategoryEnum.getLabelByCode(entity.getCategory()));
        return vo;
    }

    private DesignScreenAdminVO.Video toVideoVO(DesignScreenVideoEntity entity) {
        DesignScreenAdminVO.Video vo = new DesignScreenAdminVO.Video();
        BeanUtils.copyProperties(entity, vo);
        return vo;
    }

    private void writeHeaderRow(Workbook workbook, Sheet sheet) {
        CellStyle headerStyle = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        headerStyle.setFont(font);
        headerStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

        Row header = sheet.createRow(0);
        for (int i = 0; i < EXCEL_HEADERS.length; i++) {
            Cell cell = header.createCell(i);
            cell.setCellValue(EXCEL_HEADERS[i]);
            cell.setCellStyle(headerStyle);
        }
    }

    private boolean isRowBlank(Row row, DataFormatter formatter) {
        for (int c = 1; c < EXCEL_HEADERS.length; c++) {
            if (StrUtil.isNotBlank(getCellStr(row.getCell(c), formatter))) {
                return false;
            }
        }
        return true;
    }

    private String getCellStr(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return null;
        }
        String val = formatter.formatCellValue(cell);
        return val != null ? val.trim() : null;
    }

    private LocalDateTime parseDateTimeCell(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return null;
        }
        if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            Date date = cell.getDateCellValue();
            return date.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();
        }
        String raw = getCellStr(cell, formatter);
        if (StrUtil.isBlank(raw)) {
            return null;
        }
        String normalized = raw.replace("/", "-").trim();
        try { return LocalDateTime.parse(normalized, DATETIME_FMT); } catch (Exception ignored) {}
        try { return LocalDateTime.parse(normalized, DATETIME_MIN_FMT); } catch (Exception ignored) {}
        try { return LocalDate.parse(normalized, DATE_FMT).atStartOfDay(); } catch (Exception ignored) {}
        return null;
    }

    private BigDecimal parseDeductPoints(String raw) {
        if (StrUtil.isBlank(raw)) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        try {
            return new BigDecimal(raw.trim()).abs().setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("扣分格式不正确: " + raw);
        }
    }
}
