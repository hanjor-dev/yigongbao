package com.yigongbao.module.dashboard.screen.mapper;

import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 设计大屏实时指标聚合查询 Mapper（纯只读查询，不修改任何订单/设计业务表）
 */
@Mapper
public interface DesignScreenQueryMapper {

    /**
     * 活跃设计链路订单聚合行（1020/2010/2020，含项目预计耗时、项目积分与项数）
     */
    @Data
    class ActiveOrderMetricRow {
        private Long orderId;
        private String orderCode;
        private String publicOrderCode;
        private String patientName;
        private Long designerId;
        private String designerName;
        private Integer isUrgent;
        private Integer status;
        private LocalDateTime createTime;
        private LocalDateTime designAuditTime;
        private LocalDateTime designStartTime;
        private LocalDateTime expectedDeliveryDate;
        private Integer itemCount;
        private BigDecimal totalEstimatedHours;
        private Integer totalPoints;
    }

    /**
     * 一次性查询所有活跃设计链路订单（待审核1020、待设计2010、设计中2020）及其项目耗时、积分与项数
     */
    @Select("""
            SELECT
                om.id AS orderId,
                om.order_code AS orderCode,
                om.public_order_code AS publicOrderCode,
                om.patient_name AS patientName,
                om.designer_id AS designerId,
                om.designer_name AS designerName,
                COALESCE(om.is_urgent, 0) AS isUrgent,
                om.status AS status,
                om.create_time AS createTime,
                om.design_audit_time AS designAuditTime,
                om.design_start_time AS designStartTime,
                om.expected_delivery_date AS expectedDeliveryDate,
                COUNT(oi.id) AS itemCount,
                COALESCE(SUM(COALESCE(oi.project_estimated_hours, rp.estimated_hours, 0)), 0) AS totalEstimatedHours,
                COALESCE(SUM(COALESCE(rp.points, 0)), 0) AS totalPoints
            FROM order_main om
            LEFT JOIN order_item oi ON oi.order_id = om.id AND oi.is_deleted = 0
            LEFT JOIN rebuild_project rp ON rp.id = oi.project_id AND rp.is_deleted = 0
            WHERE om.is_deleted = 0
              AND om.status IN (1020, 2010, 2020)
            GROUP BY om.id, om.order_code, om.public_order_code, om.patient_name,
                     om.designer_id, om.designer_name, om.is_urgent, om.status,
                     om.create_time, om.design_audit_time, om.design_start_time, om.expected_delivery_date
            ORDER BY COALESCE(om.is_urgent, 0) DESC, om.create_time ASC, om.id ASC
            """)
    List<ActiveOrderMetricRow> selectActiveDesignPipelineOrders();

    @Select("""
            SELECT COUNT(*)
            FROM order_main
            WHERE is_deleted = 0
              AND status = 2030
              AND needs_physical_delivery = 1
            """)
    long countPendingDownloadOrders();

    @Select("""
            SELECT COUNT(*)
            FROM order_main
            WHERE is_deleted = 0
              AND status = 3010
            """)
    long countPendingPrintOrders();

    @Select("""
            SELECT COUNT(*)
            FROM order_main
            WHERE is_deleted = 0
              AND status <> 9010
              AND design_start_time IS NOT NULL
              AND design_start_time <= #{snapshotTime}
              AND (design_submit_time IS NULL OR design_submit_time > #{snapshotTime})
            """)
    long countDesigningAtSnapshot(@Param("snapshotTime") LocalDateTime snapshotTime);

    @Select("""
            SELECT COUNT(*)
            FROM order_main
            WHERE is_deleted = 0
              AND status NOT IN (1010, 9010)
              AND create_time >= #{startTime}
              AND create_time < #{endTime}
            """)
    long countNewOrdersBetween(@Param("startTime") LocalDateTime startTime,
                               @Param("endTime") LocalDateTime endTime);

    @Select("""
            SELECT COUNT(*)
            FROM order_main
            WHERE is_deleted = 0
              AND status NOT IN (1010, 9010)
              AND is_urgent = 1
              AND create_time >= #{startTime}
              AND create_time < #{endTime}
            """)
    long countUrgentOrdersBetween(@Param("startTime") LocalDateTime startTime,
                                  @Param("endTime") LocalDateTime endTime);

    @Data
    class CategoryCountRow {
        private String categoryCode;
        private Long itemCount;
    }

    /**
     * 统计指定时间范围内有效订单（排除草稿1010与已取消9010）各项目分类数量
     */
    @Select("""
            SELECT
                COALESCE(NULLIF(oi.category_code, ''), rp.category_code, '13.4') AS categoryCode,
                COUNT(*) AS itemCount
            FROM order_item oi
            INNER JOIN order_main om ON om.id = oi.order_id AND om.is_deleted = 0
            LEFT JOIN rebuild_project rp ON rp.id = oi.project_id AND rp.is_deleted = 0
            WHERE oi.is_deleted = 0
              AND om.status NOT IN (1010, 9010)
              AND om.create_time >= #{startTime}
              AND om.create_time < #{endTime}
            GROUP BY COALESCE(NULLIF(oi.category_code, ''), rp.category_code, '13.4')
            """)
    List<CategoryCountRow> selectProjectCategoryCounts(@Param("startTime") LocalDateTime startTime,
                                                       @Param("endTime") LocalDateTime endTime);
}
