package com.yigongbao.module.dashboard.screen.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.dto.NoticeAndVideoDTO;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenAdminVO;

import java.util.List;

/**
 * 设计大屏后台维护服务（部门工作安排、底部轮播、教学视频）
 */
public interface IDesignScreenAdminService {

    // ==================== 部门工作安排 ====================

    IPage<DesignScreenAdminVO.Schedule> pageSchedules(NoticeAndVideoDTO.SchedulePageQuery query);

    Long createSchedule(NoticeAndVideoDTO.ScheduleSave dto);

    void updateSchedule(NoticeAndVideoDTO.ScheduleSave dto);

    void updateScheduleTaskStatus(Long id, String taskStatus);

    void updateScheduleStatus(Long id, Integer status);

    void deleteSchedules(List<Long> ids);

    // ==================== 底部轮播信息 ====================

    IPage<DesignScreenAdminVO.Notice> pageNotices(NoticeAndVideoDTO.NoticePageQuery query);

    Long createNotice(NoticeAndVideoDTO.NoticeSave dto);

    void updateNotice(NoticeAndVideoDTO.NoticeSave dto);

    void updateNoticeStatus(Long id, Integer status);

    void deleteNotices(List<Long> ids);

    // ==================== 教学视频投放 ====================

    IPage<DesignScreenAdminVO.Video> pageVideos(NoticeAndVideoDTO.VideoPageQuery query);

    Long createVideo(NoticeAndVideoDTO.VideoSave dto);

    void updateVideo(NoticeAndVideoDTO.VideoSave dto);

    void updateVideoStatus(Long id, Integer status);

    void updateVideoSort(List<DesignScreenDTO.VideoSortItem> items);

    void deleteVideos(List<Long> ids);
}
