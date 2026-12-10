package com.yigongbao.module.dashboard.screen.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.dto.NoticeAndVideoDTO;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenNoticeEntity;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenScheduleEntity;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenVideoEntity;
import com.yigongbao.module.dashboard.screen.enums.ScreenNoticeCategoryEnum;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenNoticeMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenScheduleMapper;
import com.yigongbao.module.dashboard.screen.mapper.DesignScreenVideoMapper;
import com.yigongbao.module.dashboard.screen.service.IDesignScreenAdminService;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenAdminVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 设计大屏后台维护服务实现（部门工作安排、底部轮播、教学视频）
 */
@Service
@RequiredArgsConstructor
public class DesignScreenAdminServiceImpl implements IDesignScreenAdminService {

    private final DesignScreenScheduleMapper scheduleMapper;
    private final DesignScreenNoticeMapper noticeMapper;
    private final DesignScreenVideoMapper videoMapper;

    // ==================== 部门工作安排 ====================

    @Override
    public IPage<DesignScreenAdminVO.Schedule> pageSchedules(NoticeAndVideoDTO.SchedulePageQuery query) {
        NoticeAndVideoDTO.SchedulePageQuery req = query != null ? query : new NoticeAndVideoDTO.SchedulePageQuery();
        long current = req.getCurrent() != null && req.getCurrent() > 0 ? req.getCurrent() : 1L;
        long size = req.getSize() != null && req.getSize() > 0 ? Math.min(req.getSize(), 200L) : 20L;

        LambdaQueryWrapper<DesignScreenScheduleEntity> wrapper = new LambdaQueryWrapper<>();
        if (req.getScheduleDate() != null) {
            wrapper.eq(DesignScreenScheduleEntity::getScheduleDate, req.getScheduleDate());
        }
        if (StrUtil.isNotBlank(req.getDeptName())) {
            wrapper.like(DesignScreenScheduleEntity::getDeptName, req.getDeptName().trim());
        }
        if (StrUtil.isNotBlank(req.getTaskStatus())) {
            wrapper.eq(DesignScreenScheduleEntity::getTaskStatus, normalizeTaskStatus(req.getTaskStatus()));
        }
        if (req.getStatus() != null) {
            wrapper.eq(DesignScreenScheduleEntity::getStatus, req.getStatus());
        }
        if (StrUtil.isNotBlank(req.getKeyword())) {
            String kw = req.getKeyword().trim();
            wrapper.and(w -> w.like(DesignScreenScheduleEntity::getDeptName, kw)
                    .or().like(DesignScreenScheduleEntity::getTaskContent, kw)
                    .or().like(DesignScreenScheduleEntity::getScheduleTime, kw));
        }
        wrapper.orderByDesc(DesignScreenScheduleEntity::getScheduleDate)
                .orderByAsc(DesignScreenScheduleEntity::getSortOrder)
                .orderByAsc(DesignScreenScheduleEntity::getScheduleTime)
                .orderByDesc(DesignScreenScheduleEntity::getId);

        IPage<DesignScreenScheduleEntity> page = scheduleMapper.selectPage(new Page<>(current, size), wrapper);
        return page.convert(this::toScheduleVO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createSchedule(NoticeAndVideoDTO.ScheduleSave dto) {
        DesignScreenScheduleEntity entity = new DesignScreenScheduleEntity();
        applyScheduleFields(entity, dto);
        scheduleMapper.insert(entity);
        return entity.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateSchedule(NoticeAndVideoDTO.ScheduleSave dto) {
        if (dto.getId() == null) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "工作安排ID不能为空");
        }
        DesignScreenScheduleEntity existing = scheduleMapper.selectById(dto.getId());
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND, "部门工作安排不存在");
        }
        applyScheduleFields(existing, dto);
        scheduleMapper.updateById(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateScheduleTaskStatus(Long id, String taskStatus) {
        DesignScreenScheduleEntity existing = scheduleMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND, "部门工作安排不存在");
        }
        existing.setTaskStatus(normalizeTaskStatus(taskStatus));
        scheduleMapper.updateById(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateScheduleStatus(Long id, Integer status) {
        DesignScreenScheduleEntity existing = scheduleMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND, "部门工作安排不存在");
        }
        existing.setStatus(status != null && status == 1 ? 1 : 0);
        scheduleMapper.updateById(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSchedules(List<Long> ids) {
        if (ids != null && !ids.isEmpty()) {
            scheduleMapper.deleteBatchIds(ids);
        }
    }

    // ==================== 底部轮播信息 ====================

    @Override
    public IPage<DesignScreenAdminVO.Notice> pageNotices(NoticeAndVideoDTO.NoticePageQuery query) {
        NoticeAndVideoDTO.NoticePageQuery req = query != null ? query : new NoticeAndVideoDTO.NoticePageQuery();
        long current = req.getCurrent() != null && req.getCurrent() > 0 ? req.getCurrent() : 1L;
        long size = req.getSize() != null && req.getSize() > 0 ? Math.min(req.getSize(), 200L) : 20L;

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

        IPage<DesignScreenNoticeEntity> page = noticeMapper.selectPage(new Page<>(current, size), wrapper);
        return page.convert(this::toNoticeVO);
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
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "轮播信息ID不能为空");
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
        long current = req.getCurrent() != null && req.getCurrent() > 0 ? req.getCurrent() : 1L;
        long size = req.getSize() != null && req.getSize() > 0 ? Math.min(req.getSize(), 200L) : 20L;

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
                .orderByDesc(DesignScreenVideoEntity::getCreateTime);

        IPage<DesignScreenVideoEntity> page = videoMapper.selectPage(new Page<>(current, size), wrapper);
        return page.convert(this::toVideoVO);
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

    private void applyScheduleFields(DesignScreenScheduleEntity entity, NoticeAndVideoDTO.ScheduleSave dto) {
        entity.setScheduleDate(dto.getScheduleDate());
        entity.setScheduleTime(dto.getScheduleTime().trim());
        entity.setDeptName(dto.getDeptName().trim());
        entity.setTaskContent(dto.getTaskContent().trim());
        entity.setTaskStatus(normalizeTaskStatus(dto.getTaskStatus()));
        entity.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);
        entity.setStatus(dto.getStatus() != null ? dto.getStatus() : 1);
    }

    private String normalizeTaskStatus(String raw) {
        if ("done".equalsIgnoreCase(raw)) {
            return "done";
        }
        if ("doing".equalsIgnoreCase(raw)) {
            return "doing";
        }
        return "todo";
    }

    private String taskStatusLabel(String status) {
        return switch (status) {
            case "done" -> "已完成";
            case "doing" -> "进行中";
            default -> "待开始";
        };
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

    private DesignScreenAdminVO.Schedule toScheduleVO(DesignScreenScheduleEntity entity) {
        DesignScreenAdminVO.Schedule vo = new DesignScreenAdminVO.Schedule();
        BeanUtils.copyProperties(entity, vo);
        String st = normalizeTaskStatus(entity.getTaskStatus());
        vo.setTaskStatus(st);
        vo.setTaskStatusName(taskStatusLabel(st));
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
}
