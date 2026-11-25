package com.yigongbao.module.production.listener;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.event.DesignCompletedEvent;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.framework.config.MybatisPlusConfig;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.product.mapper.ProductMapper;
import com.yigongbao.module.design.mapper.*;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.process.mapper.ProductionProcessMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductMapper;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 指向已应用迁移的临时 MySQL 库。仅插入带唯一标记的合成数据。 */
@SpringJUnitConfig(ProcessingApplicationCardMySqlTest.Config.class)
@EnabledIfEnvironmentVariable(named = "YGB_PRODUCTION_IT_URL", matches = "jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/ygb_production_it_[A-Za-z0-9_]+")
class ProcessingApplicationCardMySqlTest {
    @Autowired private DesignCompletedListener listener;
    @Autowired private OrderMainMapper orders;
    @Autowired private JdbcTemplate jdbc;
    private long id;

    @BeforeEach
    void setup() {
        id = ThreadLocalRandom.current().nextLong(100000000000L, 999999999999L);
        OrderMainEntity order = new OrderMainEntity();
        order.setId(id);
        order.setOrderCode("IT-" + id);
        order.setOrderType(2);
        when(orders.selectById(id)).thenReturn(order);
    }

    @Test
    void failingSecondPackageRollsBackFirstCardAndAllItsChildren() {
        insertApplication(id, 3);
        insertApplication(id + 1, 100);
        var event = new DesignCompletedEvent(this, id, List.of(id, id + 1));
        assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM production_record WHERE order_id=?", Integer.class, id));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM production_product WHERE processing_item_id=?", Integer.class, id));
        jdbc.update("UPDATE design_processing_application_item SET quantity=1 WHERE id=?", id + 1);
        listener.onDesignCompleted(event);
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM production_record WHERE order_id=?", Integer.class, id));
    }

    @Test
    void concurrentDeliveriesCommitExactlyOneCard() throws Exception {
        insertApplication(id, 2);
        var event = new DesignCompletedEvent(this, id, List.of(id));
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Void> task = () -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                listener.onDesignCompleted(event);
                return null;
            };
            var first = workers.submit(task);
            var second = workers.submit(task);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM production_record WHERE processing_application_id=?", Integer.class, id));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM production_product WHERE processing_item_id=?", Integer.class, id));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM production_process p JOIN production_record r ON r.id=p.production_record_id WHERE r.processing_application_id=?", Integer.class, id));
        assertThrows(org.springframework.dao.DuplicateKeyException.class, () -> jdbc.update(
                "INSERT INTO production_record(record_no,order_type,design_package_id,design_package_code,production_batch_no,processing_application_id,order_id,status) VALUES (?,2,?,?,?,?,?,2030)",
                "duplicate-" + id, id, "pkg", "261125", id, id));
    }

    private void insertApplication(long packageId, int quantity) {
        jdbc.update("INSERT INTO design_package(id,order_id,order_code,package_code,package_seq,file_id) VALUES (?,?,?,?,?,?)",
                packageId, id, "IT-" + id, "PK-" + packageId, (int) (packageId - id + 1), "synthetic-file");
        jdbc.update("INSERT INTO design_processing_application(id,order_id,package_id,revision,status,archived_document_id,header_snapshot,delivery_time) VALUES (?,?,?,1,'ARCHIVED',?,JSON_OBJECT(),NOW())",
                packageId, id, packageId, packageId);
        jdbc.update("INSERT INTO design_processing_application_document(id,application_id,revision,file_id,template_version,generated_at) VALUES (?,?,1,'test-file','v1',NOW())", packageId, packageId);
        jdbc.update("INSERT INTO design_processing_application_item(id,application_id,sort_order,package_file_id,file_name,material_name,quantity) VALUES (?,?,0,?,'model.stl','resin',?)",
                packageId, packageId, packageId, quantity);
    }

    @TestConfiguration
    @EnableTransactionManagement
    @MapperScan(basePackageClasses = {ProcessingApplicationMapper.class, ProductionRecordMapper.class,
            ProductionProcessMapper.class, ProductionProductMapper.class})
    static class Config {
        @Bean DataSource dataSource() {
            return new DriverManagerDataSource(System.getenv("YGB_PRODUCTION_IT_URL"),
                    System.getenv().getOrDefault("YGB_PRODUCTION_IT_USER", "root"),
                    System.getenv().getOrDefault("YGB_PRODUCTION_IT_PASSWORD", ""));
        }
        @Bean SqlSessionFactory sqlSessionFactory(DataSource dataSource) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            factory.setGlobalConfig(new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig().setIdType(IdType.AUTO))
                    .setMetaObjectHandler(new MybatisPlusConfig().metaObjectHandler()));
            return factory.getObject();
        }
        @Bean PlatformTransactionManager transactionManager(DataSource source) { return new DataSourceTransactionManager(source); }
        @Bean JdbcTemplate jdbc(DataSource source) { return new JdbcTemplate(source); }
        @Bean OrderMainMapper orders() { return mock(OrderMainMapper.class); }
        @Bean DesignCompletedListener listener(OrderMainMapper orders, DesignPackageMapper packages,
                ProcessingApplicationMapper apps, ProcessingApplicationItemMapper items, ProcessingApplicationDocumentMapper docs,
                ProductionRecordMapper cards, ProductionProductMapper pieces, ProductionProcessMapper processes,
                ApplicationEventPublisher events) {
            var codes = mock(CodeGeneratorService.class);
            when(codes.generate(anyString())).thenAnswer(call -> UUID.randomUUID().toString());
            return new DesignCompletedListener(orders, packages, mock(DesignProductMapper.class),
                    mock(DesignProductFileMapper.class), mock(ProductMapper.class), apps, items, docs,
                    cards, pieces, processes, codes, events);
        }
    }
}
