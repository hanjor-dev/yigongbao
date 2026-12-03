package com.yigongbao.module.production.record.mapper;

import java.util.List;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yigongbao.flow.mapper.FlowOrderMapper;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.warehouse.dto.ListWarehouseDTO;
import com.yigongbao.module.production.warehouse.dto.ListWarehouseProductDTO;
import com.yigongbao.module.production.warehouse.vo.WarehouseProductVO;
import com.yigongbao.module.production.warehouse.vo.WarehouseRecordVO;
import com.yigongbao.module.production.warehouse.dto.WarehouseStatisticsQueryDTO;
import com.yigongbao.module.production.warehouse.vo.WarehouseStatisticsVO;
import com.yigongbao.module.production.record.dto.ProductionRecordStatisticsQueryDTO;
import com.yigongbao.module.production.record.vo.ProductionRecordStatisticsVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 生产流转卡 Mapper
 *
 * @author hanjor
 * @date 2026-05-27
 */
@Mapper
public interface ProductionRecordMapper extends BaseMapper<ProductionRecordEntity> {
    String PACKAGE_SUFFIX = "REGEXP_REPLACE(dp.package_code, '^.*-', '')";
    String DISPLAY_PACKAGE = "CASE WHEN NULLIF(TRIM(om.public_order_code), '') IS NULL THEN NULL "
            + "WHEN " + PACKAGE_SUFFIX + " REGEXP '^[0-9]{1,9}$' "
            + "AND dp.package_code IN (CONCAT(om.order_code, '-', " + PACKAGE_SUFFIX + "), "
            + "CONCAT(om.public_order_code, '-', " + PACKAGE_SUFFIX + ")) "
            + "THEN CONCAT(om.public_order_code, '-', " + PACKAGE_SUFFIX + ") "
            + "WHEN dp.package_seq BETWEEN 0 AND 999999999 THEN CONCAT(om.public_order_code, '-', dp.package_seq) END";
    // Match the literal token and the same numeric/alphanumeric boundaries as OrderDisplayCodes.fileName.
    String ADJACENT = "CASE WHEN om.order_code REGEXP '^[0-9]+$' THEN '[0-9]' ELSE '[A-Za-z0-9]' END";
    String BACKSLASH = "CHAR(92 USING utf8mb4)";
    String QUOTED_ORDER_CODE = "CONCAT(" + BACKSLASH + ", 'Q', REPLACE(om.order_code, CONCAT(" + BACKSLASH
            + ", 'E'), CONCAT(" + BACKSLASH + ", 'E', " + BACKSLASH + ", " + BACKSLASH + ", 'E', " + BACKSLASH
            + ", 'Q')), " + BACKSLASH + ", 'E')";
    String PRODUCT_PATTERN = "CONCAT('(?-i)(?<!', " + ADJACENT + ", ')', " + QUOTED_ORDER_CODE
            + ", '(?!', " + ADJACENT + ", ')')";
    String PUBLIC_REPLACEMENT = "REPLACE(REPLACE(COALESCE(om.public_order_code,''), " + BACKSLASH
            + ", CONCAT(" + BACKSLASH + ", " + BACKSLASH + ")), '$', CONCAT(" + BACKSLASH + ", '$'))";
    String DISPLAY_PRODUCT_NAME = "CASE WHEN NULLIF(TRIM(om.order_code),'') IS NULL "
            + "OR NULLIF(TRIM(om.public_order_code),'') IS NULL THEN NULL "
            + "ELSE REGEXP_REPLACE(p.product_name, " + PRODUCT_PATTERN + " COLLATE utf8mb4_unicode_ci, "
            + PUBLIC_REPLACEMENT + " COLLATE utf8mb4_unicode_ci) END";
    String WAREHOUSE_NAME = "<![CDATA[" + DISPLAY_PRODUCT_NAME + "]]>";
    String JOIN_PACKAGE = " LEFT JOIN design_package dp ON dp.id=r.design_package_id "
            + "AND dp.order_id=r.order_id AND dp.is_deleted=0 ";
    String MATCH_PUBLIC_CODES = "EXISTS (SELECT 1 FROM order_main om LEFT JOIN design_package dp "
            + "ON dp.order_id=om.id AND dp.is_deleted=0 "
            + "WHERE om.id=production_record.order_id AND om.is_deleted=0 AND (om.public_order_code LIKE {0} "
            + "OR (dp.id=production_record.design_package_id AND " + DISPLAY_PACKAGE + " LIKE {0})))";

    String DETAIL_CARD = "SELECT r.*, CAST(CURRENT_TIMESTAMP(6) AS DATETIME(6)) AS detail_read_time "
            + "FROM production_record r WHERE r.is_deleted=0 AND ";

    @Select(DETAIL_CARD + "r.id=#{id}")
    ProductionRecordEntity selectDetailById(@Param("id") Long id);

    @Select(DETAIL_CARD + "r.record_no=#{number}")
    ProductionRecordEntity selectDetailByRecordNo(@Param("number") String number);

    @Select("SELECT order_id FROM production_record WHERE id=#{id} AND is_deleted=0")
    Long findOrderIdForCard(@Param("id") Long id);

    /** 与主单互斥；子查询同样使用当前读，涵盖尚未投产但已有文书的包。 */
    @Select("""
            SELECT p.id FROM design_package p WHERE p.order_id=#{orderId} AND p.is_deleted=0 AND (
              EXISTS (SELECT 1 FROM production_record r WHERE r.order_id=p.order_id AND r.design_package_id=p.id AND r.is_deleted=0 FOR SHARE)
              OR EXISTS (SELECT 1 FROM design_product d WHERE d.order_id=p.order_id AND d.package_id=p.id AND d.is_deleted=0 FOR SHARE)
              OR EXISTS (SELECT 1 FROM design_instruction d WHERE d.order_id=p.order_id AND d.package_id=p.id AND d.is_deleted=0 FOR SHARE)
              OR EXISTS (SELECT 1 FROM design_drawing d WHERE d.order_id=p.order_id AND d.package_id=p.id AND d.is_deleted=0 FOR SHARE)
              OR EXISTS (SELECT 1 FROM design_processing_application a WHERE a.order_id=p.order_id AND a.package_id=p.id AND a.is_deleted=0 FOR SHARE))
            ORDER BY p.id FOR SHARE
            """)
    List<Long> findPackagesWithProductionData(@Param("orderId") Long orderId);

    String CARD_PROVIDE_UDI = "CASE WHEN r.order_type = 1 AND om.provide_udi = 1 THEN 1 ELSE 0 END AS provideUdi";

    @Select("""
            SELECT EXISTS(SELECT 1 FROM design_package p
                JOIN design_package_batch b ON b.id=p.batch_id AND b.order_id=p.order_id
                WHERE p.order_id=#{orderId} AND p.is_deleted=0 AND b.is_deleted=0
                  AND b.status IN ('UPLOADING','PRINT_INFO_EDITING')
                  AND (b.source_order_status IS NULL OR b.source_order_status<>2020) FOR UPDATE)
            """)
    boolean hasPendingLaterPackage(@Param("orderId") Long orderId);

    /** 原始设计尚未投产时创建的追加包，与原始包一同交接。 */
    @Select("SELECT id FROM design_package_batch WHERE order_id=#{orderId} AND source_order_status=2020 AND status<>'CANCELLED' AND is_deleted=0")
    List<Long> selectInitialDesignBatchIds(@Param("orderId") Long orderId);

    /** 主单锁内读取当前已交接的追加批次，完成时间相同时按批次主键区分。 */
    @Select(FlowOrderMapper.LATEST_DISPATCHED_APPEND + " FOR UPDATE")
    Long selectLatestDispatchedAppendId(@Param("orderId") Long orderId);

    @Select("""
        <script>
        SELECT COUNT(*) AS total,
               COALESCE(SUM(CASE WHEN r.status = 2030 THEN 1 ELSE 0 END), 0) AS designCompleted,
               COALESCE(SUM(CASE WHEN r.status = 3010 THEN 1 ELSE 0 END), 0) AS pendingPrint,
               COALESCE(SUM(CASE WHEN r.status = 3020 THEN 1 ELSE 0 END), 0) AS printing,
               COALESCE(SUM(CASE WHEN r.status = 3030 THEN 1 ELSE 0 END), 0) AS printCompleted,
               COALESCE(SUM(CASE WHEN r.status = 3040 THEN 1 ELSE 0 END), 0) AS printFailed,
               COALESCE(SUM(CASE WHEN r.status = 4010 THEN 1 ELSE 0 END), 0) AS postProcessing,
               COALESCE(SUM(CASE WHEN r.status = 5010 THEN 1 ELSE 0 END), 0) AS qcInProgress,
               COALESCE(SUM(CASE WHEN r.status BETWEEN 5011 AND 2147483647 AND r.status != 9010 THEN 1 ELSE 0 END), 0) AS qcCompleted,
               COALESCE(SUM(CASE WHEN r.status = 5020 THEN 1 ELSE 0 END), 0) AS qcPassed,
               COALESCE(SUM(CASE WHEN r.status = 5030 THEN 1 ELSE 0 END), 0) AS qcFailed,
               COALESCE(SUM(CASE WHEN r.status = 5040 THEN 1 ELSE 0 END), 0) AS rework,
               COALESCE(SUM(CASE WHEN r.status = 5050 THEN 1 ELSE 0 END), 0) AS packing,
               COALESCE(SUM(CASE WHEN r.status = 6010 THEN 1 ELSE 0 END), 0) AS pendingWarehouseIn,
               COALESCE(SUM(CASE WHEN r.status = 6020 THEN 1 ELSE 0 END), 0) AS warehoused,
               COALESCE(SUM(CASE WHEN r.status = 6030 THEN 1 ELSE 0 END), 0) AS warehouseOut,
               COALESCE(SUM(CASE WHEN r.status = 8010 THEN 1 ELSE 0 END), 0) AS completed
        FROM production_record r
        WHERE r.is_deleted = 0
          <if test="query.processingCenterId != null">
            AND r.processing_center_id = #{query.processingCenterId}
          </if>
          AND ${ew.sqlSegment}
          <if test="query.keyword != null and query.keyword != ''">
            AND (EXISTS (SELECT 1 FROM order_main om
                   LEFT JOIN design_package dp ON dp.order_id=om.id AND dp.is_deleted=0
                   WHERE om.id=r.order_id AND om.is_deleted=0 AND (om.public_order_code LIKE CONCAT('%', #{query.keyword}, '%')
                   OR (dp.id=r.design_package_id AND """ + " " + DISPLAY_PACKAGE + " " + """
                    LIKE CONCAT('%', #{query.keyword}, '%'))))
              OR r.patient_name LIKE CONCAT('%', #{query.keyword}, '%'))
          </if>
          <if test="query.recordNo != null and query.recordNo != ''">AND r.record_no LIKE CONCAT('%', #{query.recordNo}, '%')</if>
          <if test="query.orderCreateTimeStart != null">
            AND EXISTS (SELECT 1 FROM order_main om1 WHERE om1.id = r.order_id AND om1.is_deleted = 0
                        AND om1.create_time &gt;= #{query.orderCreateTimeStart})
          </if>
          <if test="query.orderCreateTimeEnd != null">
            AND EXISTS (SELECT 1 FROM order_main om2 WHERE om2.id = r.order_id AND om2.is_deleted = 0
                        AND om2.create_time &lt; #{query.orderCreateTimeEnd})
          </if>
        </script>
        """)
    ProductionRecordStatisticsVO selectStatistics(@Param("query") ProductionRecordStatisticsQueryDTO query,
            @Param("ew") LambdaQueryWrapper<ProductionRecordEntity> visibility);

    @Select("""
        <script>
        SELECT COUNT(DISTINCT r.id) AS total,
               COUNT(DISTINCT CASE WHEN r.status = 6010 THEN r.id END) AS pendingWarehouseIn,
               COUNT(DISTINCT CASE WHEN r.status = 6020 THEN r.id END) AS warehoused,
               COUNT(DISTINCT CASE WHEN r.status = 6030 THEN r.id END) AS warehouseOut
        FROM production_product p
        INNER JOIN production_record r ON p.production_record_id = r.id AND r.is_deleted = 0
        LEFT JOIN order_main om ON r.order_id = om.id AND om.is_deleted = 0
        WHERE p.is_deleted = 0
          <if test="query.keyword != null and query.keyword != ''">
            AND (r.record_no LIKE CONCAT('%', #{query.keyword}, '%')
              OR om.public_order_code LIKE CONCAT('%', #{query.keyword}, '%')
              OR """ + " " + WAREHOUSE_NAME + " " + """
                 LIKE CONCAT('%', #{query.keyword}, '%')
              OR p.product_no LIKE CONCAT('%', #{query.keyword}, '%'))
          </if>
          <if test="query.warehouseInTimeStart != null">AND p.warehouse_in_time &gt;= #{query.warehouseInTimeStart}</if>
          <if test="query.warehouseInTimeEnd != null">AND p.warehouse_in_time &lt; #{query.warehouseInTimeEnd}</if>
          <if test="query.warehouseOutTimeStart != null">AND p.warehouse_out_time &gt;= #{query.warehouseOutTimeStart}</if>
          <if test="query.warehouseOutTimeEnd != null">AND p.warehouse_out_time &lt; #{query.warehouseOutTimeEnd}</if>
        </script>
        """)
    WarehouseStatisticsVO selectWarehouseStatistics(@Param("query") WarehouseStatisticsQueryDTO query);

    /** 按主键锁定流转卡，串行化设备分配与释放操作。 */
    @Select("SELECT * FROM production_record WHERE id = #{id} AND is_deleted = 0 FOR UPDATE")
    ProductionRecordEntity selectByIdForUpdate(@Param("id") Long id);

    String WAREHOUSE_PRODUCT_FILTER =
            "<if test='dto.keyword != null and dto.keyword != \"\"'>" +
            "AND (r.record_no LIKE CONCAT('%', #{dto.keyword}, '%') " +
            "OR om.public_order_code LIKE CONCAT('%', #{dto.keyword}, '%') " +
            "OR " + WAREHOUSE_NAME + " LIKE CONCAT('%', #{dto.keyword}, '%') " +
            "OR p.product_no LIKE CONCAT('%', #{dto.keyword}, '%')) " +
            "</if>" +
            "<if test='dto.warehouseInTimeStart != null'>AND p.warehouse_in_time &gt;= #{dto.warehouseInTimeStart}</if>" +
            "<if test='dto.warehouseInTimeEnd != null'>AND p.warehouse_in_time &lt; #{dto.warehouseInTimeEnd}</if>" +
            "<if test='dto.warehouseOutTimeStart != null'>AND p.warehouse_out_time &gt;= #{dto.warehouseOutTimeStart}</if>" +
            "<if test='dto.warehouseOutTimeEnd != null'>AND p.warehouse_out_time &lt; #{dto.warehouseOutTimeEnd}</if>";
    String WAREHOUSE_CARD_FILTER = """
            FROM production_record r
            <if test="dto.keyword != null and dto.keyword != ''">
              LEFT JOIN order_main om ON r.order_id = om.id AND om.is_deleted = 0
            </if>
            WHERE r.is_deleted = 0
            <if test="dto.status != null">AND r.status = #{dto.status}</if>
              AND EXISTS (SELECT 1 FROM production_product p
                          WHERE p.production_record_id = r.id AND p.is_deleted = 0
            """ + WAREHOUSE_PRODUCT_FILTER + ")";
    String WAREHOUSE_CARD_ORDER = " ORDER BY r.create_time DESC, r.id DESC ";

    @Select("<script>SELECT COUNT(*) " + WAREHOUSE_CARD_FILTER + "</script>")
    long countWarehouseCards(@Param("dto") ListWarehouseDTO dto);

    @Select("<script>SELECT r.id " + WAREHOUSE_CARD_FILTER + WAREHOUSE_CARD_ORDER + "</script>")
    List<Long> selectWarehouseCardIds(Page<WarehouseRecordVO> page, @Param("dto") ListWarehouseDTO dto);

    @Select("<script>" +
            "SELECT r.id AS recordId, r.record_no AS recordNo, om.public_order_code AS orderNo, om.public_order_code AS publicOrderCode, " +
            CARD_PROVIDE_UDI + ", " +
            "r.hospital_name AS hospitalName, r.hospital_dept_name AS hospitalDeptName, " +
            "r.doctor_name AS doctorName, r.patient_name AS patientName, " +
            "r.is_urgent AS isUrgent, r.is_postal AS isPostal, r.expected_delivery_date AS expectedDeliveryDate, " +
            "r.processing_center_name AS processingCenterName, " + DISPLAY_PACKAGE + " AS designPackageCode, " +
            "r.production_batch_no AS productionBatchNo, r.material_batch_no AS materialBatchNo, r.status, " +
            "COUNT(p.id) AS totalCount, " +
            "SUM(CASE WHEN p.status = 'pending_warehouse_in' THEN 1 ELSE 0 END) AS pendingWarehouseInCount, " +
            "SUM(CASE WHEN p.status = 'warehoused' THEN 1 ELSE 0 END) AS warehousedCount, " +
            "SUM(CASE WHEN p.status = 'warehouse_out' THEN 1 ELSE 0 END) AS warehouseOutCount, " +
            "MIN(p.warehouse_in_time) AS earliestInTime, MAX(p.warehouse_out_time) AS latestOutTime " +
            "FROM production_record r " +
            "INNER JOIN production_product p ON r.id = p.production_record_id AND p.is_deleted = 0 " +
            "LEFT JOIN order_main om ON r.order_id = om.id AND om.is_deleted = 0 " +
            JOIN_PACKAGE +
            "WHERE r.is_deleted = 0 " +
            "AND r.id IN <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            WAREHOUSE_PRODUCT_FILTER +
            "GROUP BY r.id, r.record_no, r.order_code, r.order_type, om.public_order_code, om.provide_udi, r.hospital_name, r.hospital_dept_name, " +
            "r.doctor_name, r.patient_name, r.is_urgent, r.is_postal, r.expected_delivery_date, " +
            "r.processing_center_name, dp.package_code, dp.package_seq, om.order_code, r.production_batch_no, r.material_batch_no, r.status " +
            WAREHOUSE_CARD_ORDER +
            "</script>")
    List<WarehouseRecordVO> selectWarehouseCards(@Param("ids") List<Long> ids, @Param("dto") ListWarehouseDTO dto);

    default IPage<WarehouseRecordVO> listWarehouse(Page<WarehouseRecordVO> page, ListWarehouseDTO dto) {
        page.setCountId("countWarehouseCards");
        List<Long> ids = selectWarehouseCardIds(page, dto);
        page.setRecords(ids.isEmpty() ? List.of() : selectWarehouseCards(ids, dto));
        return page;
    }

    String WAREHOUSE_PIECES_FROM = """
            FROM production_product p
            JOIN production_record r ON p.production_record_id = r.id AND r.is_deleted = 0
            LEFT JOIN order_main om ON r.order_id = om.id AND om.is_deleted = 0
            WHERE p.is_deleted = 0
            <if test="dto.status != null and dto.status != ''">AND p.status = #{dto.status}</if>
            """ + WAREHOUSE_PRODUCT_FILTER;

    @Select("<script>SELECT COUNT(*) " + WAREHOUSE_PIECES_FROM + "</script>")
    long countWarehouseProducts(@Param("dto") ListWarehouseProductDTO dto);

    @Select("<script>" +
            "SELECT p.id AS productId, p.product_no AS productNo, " + WAREHOUSE_NAME + " AS productName, " +
            "p.spec_name AS specName, p.material_name AS materialName, p.color_name AS colorName, p.status, " +
            "r.record_no AS recordNo, om.public_order_code AS orderNo, om.public_order_code AS publicOrderCode, " +
            CARD_PROVIDE_UDI + ", r.hospital_name AS hospitalName, r.patient_name AS patientName, " +
            "p.warehouse_in_time AS warehouseInTime, p.warehouse_in_remark AS warehouseInRemark, " +
            "p.warehouse_out_time AS warehouseOutTime, p.warehouse_out_remark AS warehouseOutRemark " +
            WAREHOUSE_PIECES_FROM + " ORDER BY p.create_time DESC, p.id DESC</script>")
    IPage<WarehouseProductVO> selectWarehouseProducts(Page<WarehouseProductVO> page, @Param("dto") ListWarehouseProductDTO dto);

    default IPage<WarehouseProductVO> listWarehouseProducts(Page<WarehouseProductVO> page, ListWarehouseProductDTO dto) {
        page.setCountId("countWarehouseProducts");
        return selectWarehouseProducts(page, dto);
    }
}
