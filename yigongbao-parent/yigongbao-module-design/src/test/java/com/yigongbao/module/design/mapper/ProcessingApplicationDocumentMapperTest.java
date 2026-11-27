package com.yigongbao.module.design.mapper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import java.util.List;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ProcessingApplicationDocumentMapperTest {
    @Test
    void selectsOnlyCurrentDraftAndOwnedArchiveIgnoringHistoryAndDeletedDocuments() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:processing_documents;MODE=MySQL");
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("documents", new JdbcTransactionFactory(), source));
        config.addMapper(ProcessingApplicationDocumentMapper.class);
        try (var session = new MybatisSqlSessionFactoryBuilder().build(config).openSession();
             var sql = session.getConnection().createStatement()) {
            sql.execute("CREATE TABLE design_processing_application_document"
                    + "(id BIGINT PRIMARY KEY, application_id BIGINT, revision INT, is_deleted INT)");
            sql.execute("INSERT INTO design_processing_application_document VALUES "
                    + "(1,10,1,0),(2,10,2,0),(3,20,1,0),(4,20,2,0),(5,30,2,0),(6,40,2,1)");
            var draft = app(10L, null);
            var archive = app(20L, 3L);
            var invalidArchive = app(30L, 4L);
            var deleted = app(40L, null);
            var docs = session.getMapper(ProcessingApplicationDocumentMapper.class)
                    .selectCurrent(List.of(draft, archive, invalidArchive, deleted));
            assertEquals(List.of(2L, 3L), docs.stream().map(ProcessingApplicationDocumentEntity::getId).sorted().toList());
        }
    }

    private ProcessingApplicationEntity app(long id, Long archive) {
        var app = new ProcessingApplicationEntity();
        app.setId(id);
        app.setRevision(2);
        app.setStatus(archive == null ? "DRAFT" : "ARCHIVED");
        app.setArchivedDocumentId(archive);
        return app;
    }
}
