package com.yigongbao.module.order.dto.order;

import com.yigongbao.module.order.dto.draft.OrderItemDraftItemDTO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.yigongbao.module.order.dto.ProvideUdiDeserializer;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 直接创建正式订单 DTO（直提流程，不经过草稿）
 * 业务员直接填写完整信息后提交订单，跳过草稿保存步骤
 *
 * @author hanjor
 * @date 2026-03-31
 */
@Data
public class CreateOrderDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    // ==================== 草稿ID（可选） ====================
    /**
     * 草稿ID（可选）
     * 前端从草稿提交时传入，用于更新草稿状态；直接创建订单时为 null
     */
    private Long id;

    // ==================== 订单类型 ====================
    /**
     * 订单类型：1-医疗器械，2-非医疗器械
     */
    @NotNull(message = "订单类型不能为空")
    private Integer orderType;

    /** 提供UDI码：0否，1是。非医疗器械固定为0。省略时沿用已有选择，新建默认0。 */
    @Min(value = 0, message = "提供UDI码只能为0或1")
    @Max(value = 1, message = "提供UDI码只能为0或1")
    @JsonDeserialize(using = ProvideUdiDeserializer.class)
    private Integer provideUdi;

    /**
     * 是否需要实体交付：0-不需要，1-需要，2-异地打印（按不需要实体交付流程处理）
     */
    @NotNull(message = "是否需要实体交付不能为空")
    @Min(value = 0, message = "是否需要实体交付值不合法")
    @Max(value = 2, message = "是否需要实体交付值不合法")
    private Integer needsPhysicalDelivery;

    /**
     * 业务类型（字典 dict_code：11.1-业务，11.2-测试，11.3-试用，11.4-代理）
     */
    @NotBlank(message = "业务类型不能为空")
    private String businessType;

    // ==================== 机构信息 ====================
    /**
     * 提单机构ID
     */
    @NotNull(message = "提单机构不能为空")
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
    @NotNull(message = "医院不能为空")
    private Long hospitalId;

    /**
     * 医院名称
     */
    private String hospitalName;

    /**
     * 医院科室ID
     */
    private Long hospitalDeptId;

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
    @NotBlank(message = "患者姓名不能为空")
    private String patientName;

    /**
     * 患者年龄
     */
    @Min(value = 0, message = "患者年龄不能为负数")
    @Max(value = 150, message = "患者年龄不能超过150")
    private Integer patientAge;

    /**
     * 患者性别（字典 dict_code：12.1-男，12.2-女）
     */
    private String patientGender;

    // ==================== 业务信息 ====================
    /**
     * 是否加急：0-否，1-是
     */
    @Min(value = 0, message = "是否加急值不合法")
    @Max(value = 1, message = "是否加急值不合法")
    private Integer isUrgent;

    /**
     * 是否邮寄：0-否，1-是
     */
    @Min(value = 0, message = "是否邮寄值不合法")
    @Max(value = 1, message = "是否邮寄值不合法")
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

    // ==================== 重建项目列表（嵌套） ====================
    /**
     * 重建项目列表（至少1条）
     */
    @NotEmpty(message = "重建项目明细不能为空")
    @Valid
    private List<OrderItemDraftItemDTO> items;

    // ==================== 影像文件（直提流程） ====================
    /**
     * 影像数据文件ID列表（CT/MRI等）
     * 字典 dict_code=10.1，前端先上传文件再传入fileId
     */
    private List<String> imageDataFileIds;

    /**
     * 影像报告文件ID列表
     * 字典 dict_code=10.2，前端先上传文件再传入fileId
     */
    private List<String> imageReportFileIds;

    /**
     * 审批文件ID列表
     * 业务类型为测试（11.2）或试用（11.3）时必填，字典 dict_code=10.20
     */
    private List<String> approvalFileIds;
}
