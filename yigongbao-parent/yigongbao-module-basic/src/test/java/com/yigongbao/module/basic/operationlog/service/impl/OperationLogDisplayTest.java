package com.yigongbao.module.basic.operationlog.service.impl;

import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.yigongbao.module.basic.operationlog.dto.OperationLogQueryDTO;
import com.yigongbao.module.basic.operationlog.mapper.OperationLogMapper;
import java.io.ByteArrayInputStream;
import java.util.UUID;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OperationLogDisplayTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void modelNameUsesDisplayCodeAndLongerIndependentNumbersSurvive(boolean export) throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE order_main (order_code VARCHAR, public_order_code VARCHAR)");
        db.update("INSERT INTO order_main VALUES ('20261202000001','PUBLIC-A')");
        db.execute("""
                CREATE TABLE sys_operation_log (id BIGINT, user_id BIGINT, username VARCHAR, real_name VARCHAR,
                    module VARCHAR, business_type INT, business_type_name VARCHAR, operation VARCHAR, description VARCHAR,
                    request_method VARCHAR, request_url VARCHAR, request_params VARCHAR, ip VARCHAR, location VARCHAR,
                    user_agent VARCHAR, status INT, error_message VARCHAR, duration BIGINT, operation_time TIMESTAMP)
                """);
        String stored = "{\"productName\":\"STL20261202000001A\",\"batch\":\"B9202612020000017\"}";
        String expected = "{\"productName\":\"STLPUBLIC-AA\",\"batch\":\"B9202612020000017\"}";
        db.update("INSERT INTO sys_operation_log (id,request_params,duration) VALUES (1,?,5)", stored);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(OperationLogMapper.class);
        try (var session = sessions.openSession()) {
            var service = new OperationLogServiceImpl();
            ReflectionTestUtils.setField(service, "baseMapper", session.getMapper(OperationLogMapper.class));
            var query = new OperationLogQueryDTO();
            if (export) {
                var response = new MockHttpServletResponse();
                service.exportLogs(query, response);
                try (var book = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
                    assertEquals(expected, book.getSheetAt(0).getRow(1).getCell(6).getStringCellValue());
                }
            } else {
                assertEquals(expected, service.pageLogs(query).getRecords().getFirst().getRequestParams());
            }
            assertEquals(stored, db.queryForObject("SELECT request_params FROM sys_operation_log WHERE id=1", String.class));
        } finally {
            db.execute("DROP ALL OBJECTS");
        }
    }
}
