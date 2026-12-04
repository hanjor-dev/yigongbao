package com.yigongbao.module.order.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.order.dto.statistics.ReportSlice;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;
import java.util.Map;

@Mapper
public interface OrderReportMapper {
    Map<String,Object> overview(@Param("ew") LambdaQueryWrapper<OrderMainEntity> scope, @Param("s") ReportSlice slice);
    List<Map<String,Object>> daily(@Param("ew") LambdaQueryWrapper<OrderMainEntity> scope, @Param("s") ReportSlice slice);
    List<Map<String,Object>> groups(@Param("ew") LambdaQueryWrapper<OrderMainEntity> scope, @Param("s") ReportSlice slice);
    Map<String,Object> itemSummary(@Param("ew") LambdaQueryWrapper<OrderMainEntity> scope, @Param("s") ReportSlice slice);
    List<Map<String,Object>> orders(@Param("ew") LambdaQueryWrapper<OrderMainEntity> scope, @Param("s") ReportSlice slice);
}
