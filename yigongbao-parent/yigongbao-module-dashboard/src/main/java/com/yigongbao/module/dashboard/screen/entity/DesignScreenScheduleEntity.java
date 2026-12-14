package com.yigongbao.module.dashboard.screen.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 设计大屏-部门工作安排实体
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("design_screen_schedule")
public class DesignScreenScheduleEntity extends BaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private LocalDate scheduleDate;
    private String scheduleTime;
    private String deptName;
    private String taskContent;
    private String taskStatus;
    private Integer sortOrder;
    private Integer status;
}
