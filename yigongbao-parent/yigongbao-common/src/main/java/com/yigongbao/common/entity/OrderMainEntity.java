package com.yigongbao.common.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 订单主表 Entity
 * 贯穿整个业务生命周期的核心业务实体
 *
 * @author hanjor
 * @date 2026-03-31
 */
@Data
@TableName("order_main")
@EqualsAndHashCode(callSuper = false)
public class OrderMainEntity extends BaseEntity implements Serializable {

    private static final long serialVersionUID = 1L;

    // ==================== 主键与编码 ====================
    /**
     * 订单编号
     */
    private String orderCode;

    /**
     * 对外展示的虚拟单号，创建正式订单时生成且不可修改
     */
    private String publicOrderCode;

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
     * 【变更规则】
     * - 仅在订单阶段允许修改
     * - 仅允许 0→1 的变更（不需要→需要），不允许 1→0 的变更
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
     * 提单机构名称（冗余）
     */
    private String orgName;

    /**
     * 操作员ID（创建人）
     */
    private Long operatorId;

    /**
     * 操作员姓名（冗余）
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
     * 医院名称（冗余）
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

    /**
     * 提单人所属部门ID（冗余自 sys_user.dept_id，创建时填充，后续不可修改）
     */
    private Long operatorDeptId;

    /**
     * 提单人所属部门名称（冗余自 sys_user.dept_name，创建时填充，后续不可修改）
     */
    private String operatorDeptName;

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

    /**
     * 设计开始时间
     */
    private LocalDateTime designStartTime;

    /**
     * 设计提交时间
     */
    private LocalDateTime designSubmitTime;

    /**
     * 用户确认时间
     */
    private LocalDateTime userConfirmTime;

    /**
     * 生产开始时间（任意流转卡开始打印时）
     */
    private LocalDateTime productionStartTime;

    /**
     * 生产结束时间（所有流转卡后处理结束时）
     */
    private LocalDateTime productionEndTime;

    /**
     * 实际完成时间
     */
    private LocalDateTime actualCompleteTime;

    // ==================== 阶段 + 状态 ====================
    /**
     * 当前阶段：10-订单，20-设计，30-打印，40-后处理，50-质检，60-仓储，70-确认，80-完成
     */
    private Integer phase;

    /**
     * 当前状态
     */
    private Integer status;

    /**
     * 是否有待审核的取消申请：0-无，1-有
     */
    private Integer hasPendingCancelApply;

    // ==================== 当前处理人 ====================
    /**
     * 当前处理人ID
     */
    private Long currentHandlerId;

    /**
     * 当前处理人姓名
     */
    private String currentHandlerName;

    /**
     * 设计师ID
     */
    private Long designerId;

    /**
     * 设计师姓名（冗余）
     */
    private String designerName;

    /**
     * 生产员ID
     */
    private Long producerId;

    /**
     * 加工中心ID
     */
    private Long centerId;

    /**
     * 加工中心名称（冗余）
     */
    private String centerName;

    // ==================== 审核信息 ====================
    /**
     * 审核备注（驳回原因等）
     */
    private String auditRemark;

    /**
     * 设计审核备注
     */
    private String designReviewRemark;

    /**
     * 预估费用
     */
    private BigDecimal estimatedCost;

    /**
     * 影像数据评估意见
     */
    private String dataEvaluationOpinion;

    /**
     * 设计师备注
     */
    private String designerRemark;

    /** 订单的可视化模型整体备注，通过备注保存流程显式更新。 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String visualModelRemark;

    // ==================== 审核信息（区域字段仅兼容历史订单） ====================
    /**
     * 历史区域审核状态：0-待审核，1-通过，2-驳回；新订单不再使用
     */
    private Integer regionalAuditStatus;

    /**
     * 历史区域审核备注
     */
    private String regionalAuditRemark;

    /**
     * 历史区域审核时间
     */
    private LocalDateTime regionalAuditTime;

    /**
     * 历史区域审核人ID
     */
    private Long regionalAuditBy;

    /**
     * 设计审核状态：0-待审核，1-通过，2-驳回
     */
    private Integer designAuditStatus;

    /**
     * 设计审核备注
     */
    private String designAuditRemark;

    /**
     * 设计审核时间
     */
    private LocalDateTime designAuditTime;

    /**
     * 设计审核人ID
     */
    private Long designAuditBy;

    // ==================== 经典案例 ====================
    /**
     * 是否经典案例：0-否，1-是
     */
    private Integer isClassicCase;

    /**
     * 标记为经典案例的时间
     */
    private LocalDateTime classicCaseTime;

    /**
     * 标记为经典案例的操作人ID
     */
    private Long classicCaseBy;

    /**
     * 标记为经典案例的备注
     */
    private String classicCaseRemark;

    // ==================== 乐观锁 ====================
    /**
     * 版本号（乐观锁）
     */
    private Integer version;
}
