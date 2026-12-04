package com.yigongbao.module.order.dto.modify;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import com.yigongbao.module.order.dto.draft.OrderItemDraftItemDTO;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.yigongbao.module.order.dto.ProvideUdiDeserializer;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 全量修改订单 DTO
 * 前端传入完整订单数据，后端自动判断变更内容
 *
 * @author hanjor
 * @date 2026-05-22
 */
@Data
public class OrderModifyFullDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    // ==================== 订单基本信息 ====================
    private Integer orderType;

    /** 提供UDI码：0否，1是。非医疗器械固定为0。省略时沿用已有选择，新建默认0。 */
    @Min(value = 0, message = "提供UDI码只能为0或1")
    @Max(value = 1, message = "提供UDI码只能为0或1")
    @JsonDeserialize(using = ProvideUdiDeserializer.class)
    private Integer provideUdi;
    private String businessType;
    private Integer isPostal;
    private BigDecimal estimatedCost;
    private String dataEvaluationOpinion;

    // ==================== 患者信息 ====================
    private String patientName;
    private String patientGender;
    private Integer patientAge;

    // ==================== 医生信息 ====================
    private Long doctorId;
    private String doctorName;
    private String doctorPhone;

    // ==================== 医院科室 ====================
    private Long hospitalId;
    private Long hospitalDeptId;

    // ==================== 交付信息 ====================
    /** 是否需要实体交付：0-不需要，1-需要，2-异地打印（按不需要实体交付流程处理） */
    private Integer needsPhysicalDelivery;
    private String postalAddress;
    private LocalDateTime expectedDeliveryDate;
    private Integer isUrgent;

    // ==================== 重建项目（全量替换） ====================
    private List<OrderItemDraftItemDTO> items;

    // ==================== 影像文件（全量替换） ====================
    private List<String> imageDataFileIds;
    private List<String> imageReportFileIds;
    /** 免费业务审批文件，全量替换；null 表示不修改，空数组表示清空。 */
    private List<String> approvalFileIds;
}
