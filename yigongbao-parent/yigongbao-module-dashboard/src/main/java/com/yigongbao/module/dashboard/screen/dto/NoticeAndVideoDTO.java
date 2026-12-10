package com.yigongbao.module.dashboard.screen.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 部门工作安排、底部轮播信息与教学视频 DTO 集合
 */
public final class NoticeAndVideoDTO {

    private NoticeAndVideoDTO() {
    }

    @Data
    public static class SchedulePageQuery {
        private Integer current = 1;
        private Integer size = 20;
        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate scheduleDate;
        private String deptName;
        private String taskStatus;
        private Integer status;
        private String keyword;
    }

    @Data
    public static class ScheduleSave {
        private Long id;

        @JsonFormat(pattern = "yyyy-MM-dd")
        private LocalDate scheduleDate;

        @NotBlank(message = "时间不能为空")
        private String scheduleTime;

        @NotBlank(message = "部门名称不能为空")
        private String deptName;

        @NotBlank(message = "工作事项不能为空")
        private String taskContent;

        private String taskStatus = "todo";
        private Integer sortOrder = 0;
        private Integer status = 1;
    }

    @Data
    public static class ScheduleTaskStatusRequest {
        private Long id;
        @NotBlank(message = "进度状态不能为空")
        private String taskStatus;
    }

    @Data
    public static class NoticePageQuery {
        private Integer current = 1;
        private Integer size = 20;
        private String category;
        private Integer status;
        private String keyword;
    }

    @Data
    public static class NoticeSave {
        private Long id;

        @NotBlank(message = "信息分类不能为空")
        private String category;

        @NotBlank(message = "标题不能为空")
        private String title;

        @NotBlank(message = "轮播内容不能为空")
        private String content;

        private Integer isTop;
        private Integer sortOrder;

        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime startTime;

        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime endTime;

        private Integer status;
    }

    @Data
    public static class VideoPageQuery {
        private Integer current = 1;
        private Integer size = 20;
        private Integer status;
        private String keyword;
    }

    @Data
    public static class VideoSave {
        private Long id;

        @NotBlank(message = "视频标题不能为空")
        private String title;

        private String description;
        private Integer sourceType = 1;
        private String fileId;

        @NotBlank(message = "视频播放地址不能为空")
        private String videoUrl;

        private String coverUrl;
        private Integer durationSeconds;
        private Integer sortOrder;
        private Integer status;
    }
}
