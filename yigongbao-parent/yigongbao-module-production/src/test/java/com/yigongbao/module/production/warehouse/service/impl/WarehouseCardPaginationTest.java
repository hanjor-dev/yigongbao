package com.yigongbao.module.production.warehouse.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.yigongbao.framework.config.MybatisPlusConfig;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import com.yigongbao.module.production.warehouse.dto.ListWarehouseDTO;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class WarehouseCardPaginationTest {
    @Test
    void pagesDistinctCardsInStableOrderAndAggregatesOnlyMatchingProducts() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:warehouse_page;MODE=MySQL;DB_CLOSE_DELAY=-1;QUERY_STATISTICS=TRUE", "sa", "");
        var db = new JdbcTemplate(source);
        db.execute("CREATE TABLE order_main (id BIGINT PRIMARY KEY, public_order_code VARCHAR, order_code VARCHAR, provide_udi INT, is_deleted INT)");
        db.execute("CREATE TABLE design_package (id BIGINT PRIMARY KEY, order_id BIGINT, package_code VARCHAR, package_seq INT, is_deleted INT)");
        db.execute("""
                CREATE TABLE production_record (id BIGINT PRIMARY KEY, record_no VARCHAR, order_code VARCHAR, order_type INT,
                order_id BIGINT, design_package_id BIGINT, hospital_name VARCHAR, hospital_dept_name VARCHAR, doctor_name VARCHAR,
                patient_name VARCHAR, is_urgent INT, is_postal INT, expected_delivery_date TIMESTAMP, processing_center_name VARCHAR,
                production_batch_no VARCHAR, material_batch_no VARCHAR, status INT, create_time TIMESTAMP, is_deleted INT)
                """);
        db.execute("CREATE TABLE production_product (id BIGINT PRIMARY KEY, production_record_id BIGINT, is_deleted INT, status VARCHAR, "
                + "warehouse_in_time TIMESTAMP, warehouse_out_time TIMESTAMP)");
        db.execute("INSERT INTO production_record(id,status,create_time,is_deleted) VALUES "
                + "(1,6020,'2026-05-01',0),(2,6020,'2026-05-01',0),(3,6020,'2026-05-02',0),(4,6020,'2026-05-02',1)");
        db.execute("INSERT INTO production_product VALUES (1,1,0,'warehoused','2026-06-01',NULL),"
                + "(2,2,0,'warehouse_out','2026-06-02','2026-06-03'),(3,2,0,'warehoused','2026-06-01',NULL),"
                + "(4,2,0,'warehoused','2026-07-01',NULL),(5,3,1,'warehoused','2026-06-02',NULL),"
                + "(6,4,0,'warehoused','2026-06-02',NULL)");

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setPlugins(new MybatisPlusConfig().mybatisPlusInterceptor());
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(ProductionRecordMapper.class);
        try (var session = sessions.openSession()) {
            var mapper = session.getMapper(ProductionRecordMapper.class);
            var query = new ListWarehouseDTO();
            query.setStatus("6020");
            query.setWarehouseInTimeEnd(LocalDateTime.parse("2026-07-01T00:00"));
            var first = mapper.listWarehouse(new Page<>(1, 1), query);
            assertEquals(2, first.getTotal());
            var card = first.getRecords().getFirst();
            assertEquals(2L, card.getRecordId());
            assertEquals(2, card.getTotalCount());
            assertEquals(1, card.getWarehouseOutCount());
            assertEquals(1, card.getWarehousedCount());
            assertEquals(LocalDateTime.parse("2026-06-01T00:00"), card.getEarliestInTime());
            assertEquals(LocalDateTime.parse("2026-06-03T00:00"), card.getLatestOutTime());
            assertEquals(1L, mapper.listWarehouse(new Page<>(2, 1), query).getRecords().getFirst().getRecordId());
            var pastEnd = mapper.listWarehouse(new Page<>(3, 1), query);
            assertEquals(2, pastEnd.getTotal());
            assertTrue(pastEnd.getRecords().isEmpty());
        }
        var counts = db.queryForList("SELECT SQL_STATEMENT FROM INFORMATION_SCHEMA.QUERY_STATISTICS "
                + "WHERE UPPER(SQL_STATEMENT) LIKE 'SELECT COUNT(%' AND LOWER(SQL_STATEMENT) LIKE '%production_record%'", String.class);
        assertFalse(counts.isEmpty());
        for (var sql : counts) {
            assertFalse(sql.toUpperCase().contains("GROUP BY"), sql);
            assertTrue(sql.toUpperCase().contains("EXISTS"), sql);
        }
    }
}
