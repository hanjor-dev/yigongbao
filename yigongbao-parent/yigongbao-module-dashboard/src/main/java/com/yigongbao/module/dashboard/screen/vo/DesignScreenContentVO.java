package com.yigongbao.module.dashboard.screen.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 设计大屏运营展示内容 VO（部门工作安排、底部轮播、教学视频）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DesignScreenContentVO {

    private List<ScreenScheduleVO> deptSchedules;
    private List<ScreenNoticeVO> notices;
    private List<ScreenVideoVO> videos;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScreenScheduleVO {
        private Long id;
        private String time;
        private String dept;
        private String task;
        private String status;
        private String statusName;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScreenNoticeVO {
        private Long id;
        private String category;
        private String categoryName;
        private String title;
        private String content;
        private Integer isTop;
        private String publishDate;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScreenVideoVO {
        private Long id;
        private String title;
        private String description;
        private Integer sourceType;
        private String videoUrl;
        private String coverUrl;
        private Integer durationSeconds;
        private Integer sortOrder;
    }
}
