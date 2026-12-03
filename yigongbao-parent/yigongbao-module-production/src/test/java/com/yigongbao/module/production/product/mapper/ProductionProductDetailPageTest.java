package com.yigongbao.module.production.product.mapper;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.yigongbao.framework.config.MybatisPlusConfig;
import com.yigongbao.module.production.product.entity.ProductionProductEntity;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProductionProductDetailPageTest {
    @Test
    void pagesAndCountsOnlyEligibleProductsInDescendingOrder() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:product-detail;MODE=MySQL", "sa", "");
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setPlugins(new MybatisPlusConfig().mybatisPlusInterceptor());
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(ProductionProductMapper.class);
        try (var session = sessions.openSession(true)) {
            session.getConnection(); // Keep this in-memory database alive for all setup statements.
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("CREATE TABLE order_main(id BIGINT PRIMARY KEY, center_id BIGINT, is_deleted INT)");
            jdbc.execute("CREATE TABLE production_record(id BIGINT PRIMARY KEY, order_id BIGINT, processing_center_id BIGINT, is_deleted INT)");
            jdbc.execute("CREATE TABLE production_product(id BIGINT PRIMARY KEY, production_record_id BIGINT, is_deleted INT)");
            jdbc.update("INSERT INTO order_main VALUES (1,42,0),(2,43,0),(3,42,1)");
            jdbc.update("INSERT INTO production_record VALUES (1,1,99,0),(2,2,42,0),(3,2,NULL,0),(4,1,NULL,1),(5,3,99,0)");
            jdbc.update("INSERT INTO production_product VALUES (1,1,0),(2,2,0),(3,3,0),(4,4,0),(5,5,0),(6,1,1),(7,99,0)");
            var mapper = session.getMapper(ProductionProductMapper.class);
            assertPage(mapper, true, null, 1, 4, List.of(5L, 3L));
            assertPage(mapper, false, 42L, 1, 3, List.of(5L, 3L));
            assertPage(mapper, false, 42L, 2, 3, List.of(1L));
            assertPage(mapper, false, null, 1, 1, List.of(3L));
        }
    }

    private void assertPage(ProductionProductMapper mapper, boolean allCenters, Long centerId, long number,
                            long total, List<Long> expectedIds) {
        var page = new Page<ProductionProductEntity>(number, 2);
        page.setCountId("countProductDetails");
        var result = mapper.pageProductDetails(page, allCenters, centerId, null);
        assertEquals(total, result.getTotal());
        assertEquals(expectedIds, result.getRecords().stream().map(ProductionProductEntity::getId).toList());
    }
}
