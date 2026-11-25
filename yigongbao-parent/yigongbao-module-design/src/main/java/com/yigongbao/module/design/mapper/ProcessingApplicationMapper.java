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
            SELECT DISTINCT a.order_id FROM design_processing_application a
              JOIN design_processing_application_item i ON i.application_id=a.id AND i.is_deleted=0
            WHERE a.is_deleted=0 AND i.package_file_id IS NOT NULL AND i.quantity>0
              AND i.material_code IS NOT NULL AND a.order_id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> ordersWithItems(@Param("ids") List<Long> ids);

}
