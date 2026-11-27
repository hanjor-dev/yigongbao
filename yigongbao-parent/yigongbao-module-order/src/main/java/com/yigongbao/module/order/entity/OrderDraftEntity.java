package com.yigongbao.module.order.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 订单草稿表 Entity
 *
 * @author hanjor
 * @date 2026-03-31
 */
@Data
@TableName("order_draft")
@EqualsAndHashCode(callSuper = false)
public class OrderDraftEntity extends BaseEntity implements Serializable {

    private static final long serialVersionUID = 1L;

    // ==================== 主键与冗余字段 ====================
    /**
     * 操作员ID（创建人）
     */
    private Long operatorId;

    // ==================== 订单类型 ====================
    /**
     * 订单类型：1-医疗器械，2-非医疗器械
     * 【重要】此处仅定义一级分类，是否需要实体交付由 needsPhysicalDelivery 字段管理
     */
    private Integer orderType;

    /** 提供UDI码：0否，1是。非医疗器械固定为0。 */
    private Integer provideUdi;

    /**
     * 是否需要实体交付：0-不需要，1-需要，2-异地打印（按不需要实体交付流程处理）
     * 【业务说明】
     * - needsPhysicalDelivery = 1（需要实体交付）：走完整的生产流程（打印→后处理→质检→仓储）
     * - needsPhysicalDelivery = 0（不需要实体交付）或 2（异地打印）：跳过生产相关阶段，直接到确认阶段
     */
    private Integer needsPhysicalDelivery;

    /**
     * 业务类型（字典 dict_code：11.1-业务，11.2-测试，11.3-试用，11.4-代理）
     */
    private String businessType;

    // ==================== 机构信息 ====================
    /**
     * 提单机构ID
     */
    private Long orgId;

    /**
     * 提单机构名称
     */
    private String orgName;

    /**
     * 操作员姓名
     */
    private String operatorName;

    /**
     * 操作员电话
     */
    private String operatorPhone;

    // ==================== 医院与科室 ====================
    /**
     * 医院ID
     */
    private Long hospitalId;

    /**
     * 医院名称
     */
    private String hospitalName;

    /**
     * 地区ID（冗余自医院）
     */
    private Long areaId;

    /**
     * 地区名称（冗余自医院）
     */
    private String areaName;

    /**
     * 完整地区路径名称（冗余自医院，如"广东省/广州市/天河区"）
     */
    private String fullAreaName;

    /**
     * 医院科室ID
     */
    private Long hospitalDeptId;

    /**
     * 医院科室名称（冗余）
     */
    private String hospitalDeptName;

    // ==================== 医生/患者信息 ====================
    /**
     * 医生ID
     */
    private Long doctorId;

    /**
     * 医生姓名
     */
    private String doctorName;

    /**
     * 医生电话
     */
    private String doctorPhone;

    /**
     * 患者姓名
     */
    private String patientName;

    /**
     * 患者年龄
     */
    private Integer patientAge;

    /**
     * 患者性别（字典 dict_code：12.1-男，12.2-女）
     */
    private String patientGender;

    // ==================== 业务信息 ====================
    /**
     * 是否加急：0-否，1-是
     */
    private Integer isUrgent;

    /**
     * 是否邮寄：0-否，1-是
     */
    private Integer isPostal;

    /**
     * 邮寄地址
     */
    private String postalAddress;

    // ==================== 时效信息 ====================
    /**
     * 期望交付时间
     */
    private LocalDateTime expectedDeliveryDate;

    // ==================== 有效期管理 ====================
    /**
     * 过期时间（创建时间+30天）
     */
    private LocalDateTime expiresAt;

    /**
     * 状态：1-有效，2-已提交，3-已过期
     */
    private Integer status;
}
