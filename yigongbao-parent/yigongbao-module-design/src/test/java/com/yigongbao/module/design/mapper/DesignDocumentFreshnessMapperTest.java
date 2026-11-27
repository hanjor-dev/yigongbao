package com.yigongbao.module.design.mapper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import java.util.List;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class DesignDocumentFreshnessMapperTest {
    @Test
    void invalidatesOnlyTheCurrentLiveVersionForEachCategoryAndPackage() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:doc_history;MODE=MySQL");
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("versionHistory", new JdbcTransactionFactory(), source));
        config.addMapper(DesignInstructionMapper.class);
        config.addMapper(DesignDrawingMapper.class);
        try (var session = new MybatisSqlSessionFactoryBuilder().build(config).openSession();
             var sql = session.getConnection().createStatement()) {
            for (var table : List.of("design_instruction", "design_drawing")) {
                sql.execute("CREATE TABLE " + table + "(id BIGINT PRIMARY KEY, package_id BIGINT, product_category VARCHAR(6),"
                        + "version_seq INT, is_deleted INT, source_stale INT DEFAULT 0, is_confirmed INT DEFAULT 1,"
                        + "confirm_time TIMESTAMP DEFAULT TIMESTAMP '2026-01-02 03:04:05')");
            }
            sql.execute("INSERT INTO design_instruction(id,package_id,version_seq,is_deleted) VALUES "
                    + "(1,10,1,0),(2,10,2,0),(3,10,3,1),(4,20,1,0)");
            sql.execute("INSERT INTO design_drawing(id,package_id,product_category,version_seq,is_deleted) VALUES "
                    + "(1,10,NULL,1,0),(2,10,NULL,2,0),(3,10,'A',1,0),(4,10,'A',2,0),"
                    + "(5,10,'B',1,0),(6,10,'B',2,1),(7,20,'A',1,0)");
            assertEquals(1, session.getMapper(DesignInstructionMapper.class).invalidateLatest(10L));
            assertEquals(3, session.getMapper(DesignDrawingMapper.class).invalidateLatest(10L));
            for (var table : List.of("design_instruction", "design_drawing")) {
                var latest = table.equals("design_instruction") ? List.of(2) : List.of(2, 4, 5);
                try (var rows = sql.executeQuery("SELECT id,source_stale,is_confirmed,confirm_time FROM " + table)) {
                    while (rows.next()) {
                        boolean invalidated = latest.contains(rows.getInt("id"));
                        assertEquals(invalidated, rows.getBoolean("source_stale"));
                        assertEquals(!invalidated, rows.getBoolean("is_confirmed"));
                        assertEquals(invalidated, rows.getTimestamp("confirm_time") == null);
                    }
                }
            }
        }
    }
}
