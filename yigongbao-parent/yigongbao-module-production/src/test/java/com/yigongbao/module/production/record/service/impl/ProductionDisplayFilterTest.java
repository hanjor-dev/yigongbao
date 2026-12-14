package com.yigongbao.module.production.record.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.yigongbao.module.production.record.dto.ProductionRecordStatisticsQueryDTO;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProductionDisplayFilterTest {
    @Test
    void cardFilterAndStatusBucketsUseTheSameVisibleOrderAndPackage() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:production_display;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var db = new JdbcTemplate(source);
        db.execute("CREATE TABLE order_main (id BIGINT, order_code VARCHAR(50), public_order_code VARCHAR(50), is_deleted INT)");
        db.execute("CREATE TABLE design_package (id BIGINT, order_id BIGINT, package_code VARCHAR(50), package_seq INT, is_deleted INT)");
        db.execute("CREATE TABLE production_record (id BIGINT, order_id BIGINT, design_package_id BIGINT, processing_center_id BIGINT, "
                + "record_no VARCHAR(30), patient_name VARCHAR(30), status INT, is_deleted INT)");
        db.execute("INSERT INTO order_main VALUES (1,'REAL1','PUBLIC9',0), (2,'REAL2','PUBLIC8',0)");
        db.execute("INSERT INTO design_package VALUES (10,1,'REAL1-007',1,0), (11,1,'REAL1-wrong-005',12,0), (12,2,'REAL2-007',7,0)");
        db.execute("INSERT INTO production_record VALUES (1,1,10,3,'CARD-01','patientA',5010,0), "
                + "(2,1,11,3,'CARD-02','patientB',2030,0), (3,2,12,8,'CARD-03','patientC',5010,0)");

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(ProductionRecordMapper.class);
        try (var session = sessions.openSession()) {
            var mapper = session.getMapper(ProductionRecordMapper.class);
            for (var sample : java.util.Map.of("PUBLIC9",2, "PUBLIC9-007",1, "PUBLIC9-12",1, "PUBLIC9-005",0,
                    "REAL1",0, "REAL1-007",0, "PUBLIC8",0, "patientB",1).entrySet()) {
                String keyword = sample.getKey();
                var pageFilter = new LambdaQueryWrapper<ProductionRecordEntity>()
                        .eq(ProductionRecordEntity::getProcessingCenterId, 3L)
                        .and(matches -> matches.apply(ProductionRecordMapper.MATCH_PUBLIC_CODES, "%" + keyword + "%")
                                .or().like(ProductionRecordEntity::getPatientName, keyword));
                assertEquals(sample.getValue().longValue(), mapper.selectCount(pageFilter), keyword);
                var query = new ProductionRecordStatisticsQueryDTO();
                query.setKeyword(keyword);
                var scope = new LambdaQueryWrapper<ProductionRecordEntity>().eq(ProductionRecordEntity::getProcessingCenterId, 3L);
                assertEquals(sample.getValue().longValue(), mapper.selectStatistics(query, scope).getTotal(), keyword);
            }
            var query = new ProductionRecordStatisticsQueryDTO();
            query.setKeyword("PUBLIC9");
            query.setRecordNo("CARD-02");
            var result = mapper.selectStatistics(query, new LambdaQueryWrapper<ProductionRecordEntity>().apply("1=1"));
            assertEquals(1L, result.getDesignCompleted());
            assertEquals(0L, result.getQcInProgress());
        }
    }
}
