package com.yigongbao.module.design.mapper;

import com.yigongbao.module.order.service.OrderProductionRouteGuard;
import com.yigongbao.module.order.mapper.OrderModificationApplyMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import java.util.Set;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ProcessingApplicationMapper extends BaseMapper<ProcessingApplicationEntity>, OrderProductionRouteGuard {
    @Select("""
            WITH RECURSIVE region AS (
                SELECT area_code, parent_code, name FROM sys_area
                WHERE id = COALESCE((SELECT area_id FROM sys_org WHERE id = #{hospitalId}), #{areaId})
                UNION DISTINCT
                SELECT a.area_code, a.parent_code, a.name FROM sys_area a JOIN region r ON a.area_code = r.parent_code
                WHERE r.parent_code != 0
            )
            SELECT name FROM region WHERE parent_code = 0
            """)
    String hospitalProvince(@Param("hospitalId") Long hospitalId, @Param("areaId") Long areaId);

    @Override
    @Select("""
            SELECT EXISTS (SELECT 1 FROM design_product WHERE order_id=#{orderId} AND is_deleted=0 FOR SHARE)
                OR EXISTS (SELECT 1 FROM design_processing_application WHERE order_id=#{orderId} AND is_deleted=0 FOR SHARE)
                OR EXISTS (SELECT 1 FROM production_record WHERE order_id=#{orderId} AND is_deleted=0 FOR SHARE)
                OR EXISTS (SELECT 1 FROM design_instruction WHERE order_id=#{orderId} AND is_deleted=0 FOR SHARE)
                OR EXISTS (SELECT 1 FROM design_drawing WHERE order_id=#{orderId} AND is_deleted=0 FOR SHARE)
                OR EXISTS (SELECT 1 FROM order_modification_apply a
                           WHERE a.order_id=#{orderId} AND a.is_deleted=0 AND a.status=2
                             AND JSON_LENGTH(
            """ + OrderModificationApplyMapper.PROTECTED_IDS + ") > 0 FOR SHARE)")
    boolean hasProductionData(Long orderId);

    @Select("SELECT EXISTS (SELECT 1 FROM production_record WHERE design_package_id=#{packageId} AND is_deleted=0)")
    boolean packageIssued(Long packageId);


    @Select("""
            <script>
            SELECT DISTINCT design_package_id FROM production_record
            WHERE order_id=#{orderId} AND processing_application_id IS NULL AND is_deleted=0 AND design_package_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> legacyIssuedPackages(@Param("orderId") Long orderId, @Param("ids") java.util.Set<Long> ids);

    String NO_SAVED_APPLICATION = """
            AND NOT EXISTS (SELECT 1 FROM design_processing_application a WHERE a.order_id=d.order_id
                AND a.package_id=d.package_id AND a.is_deleted=0)
            """;

    @Select("<script>SELECT DISTINCT r.design_package_id FROM production_record r WHERE r.order_id=#{orderId}"
            + " AND r.processing_application_id IS NULL AND " + DesignPackageMapper.HISTORICAL_CARD
            + """
             AND r.design_package_id IN <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>
             UNION SELECT d.package_id FROM design_product d WHERE d.order_id=#{orderId} AND d.is_deleted=0
             AND d.package_id IN <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>
             """ + NO_SAVED_APPLICATION + "</script>")
    List<Long> historicalLegacyPackages(@Param("orderId") Long orderId, @Param("ids") Set<Long> ids);

    @Select("""
            <script>
            SELECT DISTINCT a.order_id FROM design_processing_application a
              JOIN design_processing_application_item i ON i.application_id=a.id AND i.is_deleted=0
            WHERE a.is_deleted=0 AND i.package_file_id IS NOT NULL AND i.quantity>0
              AND i.material_code IS NOT NULL AND a.package_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            UNION
            SELECT r.order_id FROM production_record r WHERE
            """ + DesignPackageMapper.HISTORICAL_CARD + """
              AND r.processing_application_id IS NULL AND r.design_package_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            <if test="historicalProcessingIds != null and !historicalProcessingIds.isEmpty()">
            UNION SELECT d.order_id FROM design_product d
              JOIN design_package p ON p.id=d.package_id AND p.order_id=d.order_id AND p.is_deleted=0
            WHERE d.is_deleted=0 AND d.package_id IN
              <foreach collection="historicalProcessingIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            """ + NO_SAVED_APPLICATION + "</if></script>")
    List<Long> ordersWithItemsForPackages(@Param("ids") List<Long> ids,
                                          @Param("historicalProcessingIds") List<Long> historicalProcessingIds);

}
