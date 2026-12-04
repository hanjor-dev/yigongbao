package com.yigongbao.module.design.mapper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import java.util.List;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class DesignPackageAssociationTest {
    @Test
    void resolvesOnlyLivePackageEvidenceAndPreservesConflicts() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:branch_matrix;MODE=MySQL");
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("matrix", new JdbcTransactionFactory(), source));
        config.addMapper(DesignPackageMapper.class);
        try (var session = new MybatisSqlSessionFactoryBuilder().build(config).openSession();
             var sql = session.getConnection().createStatement()) {
            sql.execute("CREATE TABLE design_package(id BIGINT PRIMARY KEY, order_id BIGINT, is_deleted INT)");
            sql.execute("CREATE TABLE production_record(design_package_id BIGINT, order_id BIGINT, order_type INT, processing_application_id BIGINT, is_deleted INT)");
            sql.execute("CREATE TABLE design_processing_application(package_id BIGINT, order_id BIGINT, status VARCHAR(16), is_deleted INT)");
            for (var table : List.of("design_product", "design_instruction", "design_drawing")) {
                sql.execute("CREATE TABLE " + table + "(package_id BIGINT, order_id BIGINT, is_deleted INT)");
            }
            for (int id = 1; id <= 11; id++) sql.execute("INSERT INTO design_package VALUES (" + id + ", 42, 0)");
            sql.execute("INSERT INTO design_product VALUES (1,42,1),(2,42,0),(4,42,0),(5,42,0),(6,42,0)");
            sql.execute("INSERT INTO design_instruction VALUES (1,99,0),(7,42,0)");
            sql.execute("INSERT INTO design_drawing VALUES (8,42,0)");
            sql.execute("INSERT INTO design_processing_application VALUES (1,42,'DRAFT',1),(3,42,'DRAFT',0),(4,42,'DRAFT',0),(5,42,'ARCHIVED',0),(9,42,'ARCHIVED',0)");
            sql.execute("INSERT INTO production_record VALUES (1,42,1,NULL,1),(6,42,2,NULL,0),(9,42,1,NULL,0),(10,42,1,NULL,0),(10,42,2,5,0),(11,42,1,NULL,0)");
            var mapper = session.getMapper(DesignPackageMapper.class);
            Integer[] expected = {null, 1, 2, 3, 2, 2, 1, 1, 3, 3, 1};
            var ids = java.util.stream.LongStream.rangeClosed(1, expected.length).boxed().toList();
            var all = mapper.selectAssociations(ids);
            assertEquals(ids.size(), all.size());
            for (var row : all) {
                assertEquals(expected[row.packageId().intValue() - 1], row.branch());
                assertEquals(row.branch(), mapper.selectAssociatedType(42L, row.packageId()));
                assertNull(mapper.selectAssociatedType(99L, row.packageId()));
            }
        }
    }
}
