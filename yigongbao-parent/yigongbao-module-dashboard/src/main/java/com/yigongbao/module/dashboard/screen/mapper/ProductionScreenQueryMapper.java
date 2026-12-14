package com.yigongbao.module.dashboard.screen.mapper;

import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 生产信息大屏纯只读聚合查询 Mapper
 */
@Mapper
public interface ProductionScreenQueryMapper {

    @Select("""
            <script>
            SELECT
                COUNT(*) AS totalOrders,
                COALESCE(SUM(CASE WHEN is_urgent = 1 THEN 1 ELSE 0 END), 0) AS urgentOrders,
                COALESCE(SUM(COALESCE(total_product_count, 0)), 0) AS totalProducts,
                COALESCE(SUM(CASE WHEN status IN (6020, 6030, 8010) THEN 1 ELSE 0 END), 0) AS completedOrders,
                COALESCE(SUM(CASE WHEN status IN (3010, 3020, 3030, 4010, 5010, 5020, 5030, 5040, 5050, 6010) THEN 1 ELSE 0 END), 0) AS inProgressOrders,
                COALESCE(SUM(CASE WHEN order_type = 1 THEN 1 ELSE 0 END), 0) AS medicalCount,
                COALESCE(SUM(CASE WHEN order_type = 2 THEN 1 ELSE 0 END), 0) AS nonMedicalCount,
                AVG(CASE WHEN print_start_time IS NOT NULL AND print_finish_time IS NOT NULL
                              AND print_finish_time &gt;= print_start_time
                         THEN TIMESTAMPDIFF(MINUTE, print_start_time, print_finish_time)
                         ELSE NULL END) AS avgPrintMinutes,
                COALESCE(SUM(COALESCE(qualified_count, 0)), 0) AS qualifiedCount,
                COALESCE(SUM(COALESCE(unqualified_count, 0)), 0) AS unqualifiedCount,
                AVG(CASE WHEN status IN (6020, 6030, 8010) AND update_time &gt;= create_time
                         THEN TIMESTAMPDIFF(HOUR, create_time, update_time)
                         ELSE NULL END) AS avgDeliveryHours
            FROM production_record
            WHERE is_deleted = 0
              AND status &lt;&gt; 9010
              AND create_time &gt;= #{startTime}
              AND create_time &lt; #{endTime}
              <if test="centerId != null">
                AND processing_center_id = #{centerId}
              </if>
            </script>
            """)
    PeriodStatsRow selectPeriodStats(@Param("startTime") LocalDateTime startTime,
                                     @Param("endTime") LocalDateTime endTime,
                                     @Param("centerId") Long centerId);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM production_record
            WHERE is_deleted = 0
              AND status IN (6010, 6020, 6030, 8010)
              AND update_time &gt;= #{startTime}
              AND update_time &lt; #{endTime}
              <if test="centerId != null">
                AND processing_center_id = #{centerId}
              </if>
            </script>
            """)
    Long selectCompletedCountByUpdateTime(@Param("startTime") LocalDateTime startTime,
                                          @Param("endTime") LocalDateTime endTime,
                                          @Param("centerId") Long centerId);

    @Select("""
            <script>
            SELECT
                COALESCE(SUM(CASE WHEN status = 3010 THEN 1 ELSE 0 END), 0) AS pendingPrint,
                COALESCE(SUM(CASE WHEN status = 3020 THEN 1 ELSE 0 END), 0) AS printing,
                COALESCE(SUM(CASE WHEN status IN (3030, 4010) THEN 1 ELSE 0 END), 0) AS postProcessing,
                COALESCE(SUM(CASE WHEN status IN (5010, 5020, 5030, 5040) THEN 1 ELSE 0 END), 0) AS qc,
                COALESCE(SUM(CASE WHEN status = 5050 THEN 1 ELSE 0 END), 0) AS packing,
                COALESCE(SUM(CASE WHEN status IN (6010, 6020, 6030, 8010)
                                       AND update_time &gt;= #{todayStart}
                                       AND update_time &lt; #{todayEnd}
                                  THEN 1 ELSE 0 END), 0) AS completedToday,
                COALESCE(SUM(CASE WHEN status IN (3010, 3020, 3030, 4010, 5010, 5020, 5030, 5040, 5050, 6010)
                                  THEN 1 ELSE 0 END), 0) AS activeTotal,
                COALESCE(SUM(CASE WHEN status IN (3010, 3020, 3030, 4010, 5010, 5020, 5030, 5040, 5050, 6010)
                                       AND is_urgent = 1
                                  THEN 1 ELSE 0 END), 0) AS activeUrgent
            FROM production_record
            WHERE is_deleted = 0
              AND status &lt;&gt; 9010
              <if test="centerId != null">
                AND processing_center_id = #{centerId}
              </if>
            </script>
            """)
    ProcessCountsRow selectProcessCounts(@Param("todayStart") LocalDateTime todayStart,
                                         @Param("todayEnd") LocalDateTime todayEnd,
                                         @Param("centerId") Long centerId);

    @Select("""
            <script>
            SELECT
                COALESCE(SUM(CASE WHEN status IN (3010, 3020, 3030, 4010, 5010, 5020, 5030, 5040, 5050, 6010)
                                  THEN 1 ELSE 0 END), 0) AS activeTotal,
                COALESCE(SUM(CASE WHEN status IN (3010, 3020, 3030, 4010, 5010, 5020, 5030, 5040, 5050, 6010)
                                       AND is_urgent = 1
                                  THEN 1 ELSE 0 END), 0) AS activeUrgent
            FROM production_record
            WHERE is_deleted = 0
              AND status &lt;&gt; 9010
              AND create_time &lt; #{todayStart}
              <if test="centerId != null">
                AND processing_center_id = #{centerId}
              </if>
            </script>
            """)
    ActiveCountsRow selectYesterdayActiveCounts(@Param("todayStart") LocalDateTime todayStart,
                                                @Param("centerId") Long centerId);

    @Select("""
            <script>
            SELECT
                <choose>
                    <when test="granularity == 'today'">
                        FLOOR(HOUR(create_time) / 4)
                    </when>
                    <when test="granularity == 'week'">
                        WEEKDAY(create_time)
                    </when>
                    <when test="granularity == 'month'">
                        FLOOR((DAY(create_time) - 1) / 7) + 1
                    </when>
                    <otherwise>
                        MONTH(create_time)
                    </otherwise>
                </choose> AS bucketKey,
                COALESCE(SUM(COALESCE(total_product_count, 0)), 0) AS totalValue
            FROM production_record
            WHERE is_deleted = 0
              AND status &lt;&gt; 9010
              AND create_time &gt;= #{startTime}
              AND create_time &lt; #{endTime}
              <if test="centerId != null">
                AND processing_center_id = #{centerId}
              </if>
            GROUP BY bucketKey
            ORDER BY bucketKey ASC
            </script>
            """)
    List<CapacityBucketRow> selectCapacityBuckets(@Param("granularity") String granularity,
                                                  @Param("startTime") LocalDateTime startTime,
                                                  @Param("endTime") LocalDateTime endTime,
                                                  @Param("centerId") Long centerId);

    @Select("""
            <script>
            SELECT id, center_code AS centerCode, center_name AS centerName, connection_status AS connectionStatus
            FROM processing_center
            WHERE is_deleted = 0
              AND status = 1
              <if test="centerId != null">
                AND id = #{centerId}
              </if>
            ORDER BY id ASC
            </script>
            """)
    List<CenterRow> selectActiveCenters(@Param("centerId") Long centerId);

    @Select("""
            <script>
            SELECT id, device_id AS deviceId, device_name AS deviceName, device_type AS deviceType,
                   center_id AS centerId, state, connection_status AS connectionStatus,
                   processing_minutes AS processingMinutes
            FROM device
            WHERE is_deleted = 0
              <if test="centerId != null">
                AND center_id = #{centerId}
              </if>
            ORDER BY center_id ASC, id ASC
            </script>
            """)
    List<DeviceRow> selectAllDevices(@Param("centerId") Long centerId);

    @Select("""
            <script>
            SELECT print_device_id AS printDeviceId, print_device_code AS printDeviceCode,
                   processing_center_id AS processingCenterId, production_batch_no AS productionBatchNo,
                   record_no AS recordNo, print_start_time AS printStartTime
            FROM production_record
            WHERE is_deleted = 0
              AND status = 3020
              <if test="centerId != null">
                AND processing_center_id = #{centerId}
              </if>
            ORDER BY update_time DESC
            </script>
            """)
    List<PrintingRecordRow> selectPrintingRecords(@Param("centerId") Long centerId);

    @Select("""
            <script>
            SELECT
                processing_center_id AS centerId,
                COALESCE(SUM(CASE WHEN status = 3010 AND create_time &lt; #{pendingPrintDeadline} THEN 1 ELSE 0 END), 0) AS pendingTimeoutCount,
                COALESCE(SUM(CASE WHEN status = 3020 AND COALESCE(print_start_time, update_time) &lt; #{printingDeadline} THEN 1 ELSE 0 END), 0) AS printingTimeoutCount
            FROM production_record
            WHERE is_deleted = 0
              AND status IN (3010, 3020)
              AND processing_center_id IS NOT NULL
              <if test="centerId != null">
                AND processing_center_id = #{centerId}
              </if>
            GROUP BY processing_center_id
            </script>
            """)
    List<CenterTimeoutRow> selectCenterTimeoutCounts(@Param("centerId") Long centerId,
                                                     @Param("pendingPrintDeadline") LocalDateTime pendingPrintDeadline,
                                                     @Param("printingDeadline") LocalDateTime printingDeadline);

    @Select("SELECT config_value FROM sys_config WHERE config_key = #{configKey} AND is_deleted = 0 LIMIT 1")
    String selectSysConfigValue(@Param("configKey") String configKey);

    @Select("""
            <script>
            SELECT record_no AS recordNo,
                   is_urgent AS isUrgent,
                   status,
                   product_name AS productName,
                   processing_center_name AS processingCenterName,
                   print_start_time AS printStartTime,
                   print_device_id AS printDeviceId
            FROM production_record
            WHERE is_deleted = 0
              AND status &lt;&gt; 9010
              <if test="centerId != null">
                AND processing_center_id = #{centerId}
              </if>
            ORDER BY is_urgent DESC, update_time DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<WorkOrderRow> selectLatestWorkOrders(@Param("centerId") Long centerId,
                                              @Param("limit") int limit);

    @Data
    class PeriodStatsRow {
        private Long totalOrders;
        private Long urgentOrders;
        private Long totalProducts;
        private Long completedOrders;
        private Long inProgressOrders;
        private Long medicalCount;
        private Long nonMedicalCount;
        private Double avgPrintMinutes;
        private Long qualifiedCount;
        private Long unqualifiedCount;
        private Double avgDeliveryHours;
    }

    @Data
    class ProcessCountsRow {
        private Long pendingPrint;
        private Long printing;
        private Long postProcessing;
        private Long qc;
        private Long packing;
        private Long completedToday;
        private Long activeTotal;
        private Long activeUrgent;
    }

    @Data
    class ActiveCountsRow {
        private Long activeTotal;
        private Long activeUrgent;
    }

    @Data
    class CapacityBucketRow {
        private Integer bucketKey;
        private Long totalValue;
    }

    @Data
    class CenterRow {
        private Long id;
        private String centerCode;
        private String centerName;
        private Integer connectionStatus;
    }

    @Data
    class DeviceRow {
        private Long id;
        private String deviceId;
        private String deviceName;
        private String deviceType;
        private Long centerId;
        private Integer state;
        private Integer connectionStatus;
        private Integer processingMinutes;
    }

    @Data
    class PrintingRecordRow {
        private Long printDeviceId;
        private String printDeviceCode;
        private Long processingCenterId;
        private String productionBatchNo;
        private String recordNo;
        private LocalDateTime printStartTime;
    }

    @Data
    class CenterTimeoutRow {
        private Long centerId;
        private Long pendingTimeoutCount;
        private Long printingTimeoutCount;
    }

    @Data
    class WorkOrderRow {
        private String recordNo;
        private Integer isUrgent;
        private Integer status;
        private String productName;
        private String processingCenterName;
        private LocalDateTime printStartTime;
        private Long printDeviceId;
    }
}
