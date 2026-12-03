package com.yigongbao.module.basic.operationlog.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.basic.operationlog.entity.OperationLogEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 操作日志 Mapper
 *
 * @author hanjor
 * @date 2026-03-24
 */
@Mapper
public interface OperationLogMapper extends BaseMapper<OperationLogEntity> {
    record OrderNumber(String realCode, String publicCode) {}

    @Select("""
            <script>SELECT order_code, public_order_code FROM order_main WHERE order_code IN
            <foreach collection="values" item="code" open="(" separator="," close=")">#{code}</foreach></script>
            """)
    List<OrderNumber> findOrderNumbers(@Param("values") List<String> values);

}
