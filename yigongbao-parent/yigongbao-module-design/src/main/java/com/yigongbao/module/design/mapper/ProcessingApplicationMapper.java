package com.yigongbao.module.design.mapper;

import com.yigongbao.module.order.service.OrderProductionRouteGuard;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;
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
            """)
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

    @Select("""
            <script>
            SELECT DISTINCT a.order_id FROM design_processing_application a
              JOIN design_processing_application_item i ON i.application_id=a.id AND i.is_deleted=0
            WHERE a.is_deleted=0 AND i.package_file_id IS NOT NULL AND i.quantity>0
              AND i.material_code IS NOT NULL AND a.package_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            UNION
            SELECT r.order_id FROM production_record r WHERE r.is_deleted=0
              AND r.processing_application_id IS NULL AND r.design_package_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> ordersWithItemsForPackages(@Param("ids") List<Long> ids);

}
