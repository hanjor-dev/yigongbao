package com.yigongbao.flow.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.flow.enums.FlowActionEnum;
import com.yigongbao.flow.mapper.FlowOrderMapper;
import com.yigongbao.flow.operator.FlowOperator;
import com.yigongbao.flow.rules.FlowStatusTransitionRules;
import com.yigongbao.flow.service.FlowStatusHistoryService;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class FlowProductionHandoffTest {
    @Test
    void postPrintingFollowsActiveCardsInThisHandoffAcrossBothParentTypes() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:mixed_flow;MODE=MySQL");
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("mixed_flow", new JdbcTransactionFactory(), source));
        config.addMapper(FlowOrderMapper.class);
        try (var session = new MybatisSqlSessionFactoryBuilder().build(config).openSession(true);
             var sql = session.getConnection().createStatement()) {
            sql.execute("CREATE TABLE design_package_batch(id BIGINT PRIMARY KEY, order_id BIGINT, source_order_status INT, status VARCHAR(32), completed_time TIMESTAMP, is_deleted INT)");
            sql.execute("CREATE TABLE production_record(order_id BIGINT, batch_id BIGINT, order_type INT, status INT, is_deleted INT)");
            sql.execute("INSERT INTO design_package_batch VALUES(7,10,2020,'COMPLETED',CURRENT_TIMESTAMP,0)");
            sql.execute("INSERT INTO production_record VALUES(10,NULL,2,5010,0),(10,7,1,4010,0)");

            var order = new OrderMainEntity();
            order.setId(10L);
            order.setPhase(30);
            order.setStatus(3030);
            order.setOrderType(2);
            var orders = spy(new FlowOrderServiceImpl(session.getMapper(FlowOrderMapper.class)));
            doReturn(order).when(orders).getById(10L);
            var history = mock(FlowStatusHistoryService.class);
            var flow = new FlowStateMachineServiceImpl(orders, new FlowStatusTransitionRules(), history);
            var operator = FlowOperator.of(1L, "tester");
            var action = FlowActionEnum.START_POST_PROCESSING;
            assertEquals(4010, flow.executeTransition(10L, action, operator).getFinalStatus());
            verify(history).recordTransition(10L, null, 40, 3030, 4010, action.getCode(), action.getName(), operator);

            // 仅本次追加的有效卡决定流程；上次医疗卡及本次已取消卡不再要求后处理。
            sql.execute("INSERT INTO design_package_batch VALUES (8,10,6030,'COMPLETED',CURRENT_TIMESTAMP,0)");
            sql.execute("INSERT INTO production_record VALUES (10,8,2,5010,0),(10,8,1,9010,0),(10,8,1,4010,1)");
            session.clearCache();
            order.setOrderType(1);
            assertEquals(5010, flow.executeTransition(10L, action, operator).getFinalStatus());
            verify(history).recordTransition(10L, null, 50, 3030, 5010, action.getCode(), action.getName(), operator);
        }
    }
}
