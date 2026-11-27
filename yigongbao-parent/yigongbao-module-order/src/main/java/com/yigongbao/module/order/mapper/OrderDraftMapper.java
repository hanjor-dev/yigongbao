package com.yigongbao.module.order.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.order.entity.OrderDraftEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 订单草稿 Mapper
 *
 * @author hanjor
 * @date 2026-03-31
 */
@Mapper
public interface OrderDraftMapper extends BaseMapper<OrderDraftEntity> {

    @Select("SELECT * FROM order_draft WHERE id = #{id} AND is_deleted = 0 FOR UPDATE")
    OrderDraftEntity selectByIdForUpdate(@Param("id") Long id);
}
