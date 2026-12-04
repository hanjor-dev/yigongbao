package com.yigongbao.flow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.common.entity.OrderMainEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 订单主表 Mapper
 * 供 flow 模块的 FlowOrderService 使用
 *
 * @author hanjor
 * @date 2026-04-01
 */
@Mapper
public interface FlowOrderMapper extends BaseMapper<OrderMainEntity> {

    String LATEST_DISPATCHED_APPEND = """
            SELECT id FROM design_package_batch
            WHERE order_id=#{orderId} AND is_deleted=0 AND status='COMPLETED'
              AND (source_order_status IS NULL OR source_order_status<>2020)
            ORDER BY completed_time DESC, id DESC LIMIT 1
            """;

    /** 本次交接有任一有效医疗卡（1）就需要后处理；纯非医疗卡（2）可直接质检。 */
    @Select("""
            SELECT MIN(r.order_type) FROM production_record r
            LEFT JOIN design_package_batch b ON b.id=r.batch_id AND b.order_id=r.order_id AND b.is_deleted=0 AND b.status<>'CANCELLED'
            LEFT JOIN (
            """ + LATEST_DISPATCHED_APPEND + """
            ) latest ON 1=1
            WHERE r.order_id=#{orderId} AND r.is_deleted=0 AND r.status NOT IN (3040,5040,9010)
              AND (r.batch_id=latest.id OR
                   (latest.id IS NULL AND (r.batch_id IS NULL OR b.source_order_status=2020)))
            """)
    Integer selectCurrentProductionType(@Param("orderId") Long orderId);
}
