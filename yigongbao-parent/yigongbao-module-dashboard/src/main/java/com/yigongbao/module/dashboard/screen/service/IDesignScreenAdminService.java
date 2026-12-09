package com.yigongbao.module.dashboard.screen.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.dto.ErrorRecordDTO;
import com.yigongbao.module.dashboard.screen.dto.NoticeAndVideoDTO;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenAdminVO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 设计大屏后台维护服务（出错信息台账 + Excel、底部轮播、教学视频）
 */
public interface IDesignScreenAdminService {

    // ==================== 出错信息台账 ====================

    IPage<DesignScreenAdminVO.ErrorRecord> pageErrorRecords(ErrorRecordDTO.PageQuery query);

    Long createErrorRecord(ErrorRecordDTO.Save dto, Long operatorId, String operatorName);

    void updateErrorRecord(ErrorRecordDTO.Save dto, Long operatorId, String operatorName);

    void deleteErrorRecords(List<Long> ids);

    DesignScreenAdminVO.ErrorRecordAutofill autofillByOrderCode(String orderCode);

    byte[] buildErrorRecordTemplate();

    DesignScreenAdminVO.ImportResult importErrorRecordsExcel(MultipartFile file, Long operatorId, String operatorName);

    byte[] exportErrorRecordsExcel(ErrorRecordDTO.PageQuery query);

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
