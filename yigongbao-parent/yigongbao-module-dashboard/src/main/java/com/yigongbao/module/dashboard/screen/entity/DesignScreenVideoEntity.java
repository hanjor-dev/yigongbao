package com.yigongbao.module.dashboard.screen.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 设计大屏-教学视频投放实体
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("design_screen_video")
public class DesignScreenVideoEntity extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String title;
    private String description;
    private Integer sourceType;
    private String fileId;
    private String videoUrl;
    private String coverUrl;
    private Integer durationSeconds;
    private Integer sortOrder;
    private Integer status;
}
