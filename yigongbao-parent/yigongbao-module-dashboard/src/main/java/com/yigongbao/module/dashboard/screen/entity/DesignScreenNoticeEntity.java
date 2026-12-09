package com.yigongbao.module.dashboard.screen.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 设计大屏-底部轮播信息实体
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("design_screen_notice")
public class DesignScreenNoticeEntity extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String category;
    private String title;
    private String content;
    private Integer isTop;
    private Integer sortOrder;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private Integer status;
}
