package com.yigongbao.module.design.service.impl;

import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import com.yigongbao.module.design.helper.ProcessingApplicationExcelBuilder;
import com.yigongbao.module.design.helper.ProcessingApplicationSnapshot;
import com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessingApplicationDocumentsTest {
    private final ProcessingApplicationDocumentMapper mapper = mock();
    private final ProcessingApplicationExcelBuilder excel = mock();
    private final FileService files = mock();
    private final ProcessingApplicationSnapshot snapshot = mock();
    private final ProcessingApplicationEntity app = new ProcessingApplicationEntity();
    private ProcessingApplicationDocuments docs;
    private TransactionTemplate outer;

    @BeforeEach void setup() {
        var db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:app_document");
        var transactions = new DataSourceTransactionManager(db);
        outer = new TransactionTemplate(transactions);
        docs = new ProcessingApplicationDocuments(mapper, files, excel, transactions);
        app.setId(3L); app.setRevision(2); app.setStatus("DRAFT");
    }

    @Test void cachedRevisionAndFrozenDocumentReuseTheirSavedFile() {
        var doc = new ProcessingApplicationDocumentEntity();
        doc.setId(6L); doc.setApplicationId(3L); doc.setRevision(2); doc.setFileId("f6");
        when(mapper.selectOne(any())).thenReturn(doc);
        assertSame(doc, docs.ensure(app, "P2", snapshot));
        app.setStatus("ARCHIVED"); app.setArchivedDocumentId(6L);
        when(mapper.selectById(6L)).thenReturn(doc);
        assertSame(doc, docs.ensure(app, "P2", snapshot));
        verifyNoInteractions(excel, files);
    }

    @Test void storageFailureCannotCreateDocument() {
        when(excel.build(snapshot)).thenReturn(new byte[]{1});
        when(files.uploadBytes(any(), any(), any())).thenThrow(new IllegalStateException("store unavailable"));
        assertThrows(IllegalStateException.class, () -> outer.execute(tx -> docs.ensure(app, "P2", snapshot)));
        verify(mapper, never()).insert(any(ProcessingApplicationDocumentEntity.class));
    }

    @Test void localStorageAlsoExposesADownloadAddress() {
        var doc = new ProcessingApplicationDocumentEntity();
        doc.setFileId("local"); doc.setId(7L); doc.setRevision(1);
        var file = new FileVO();
        file.setFileName("申请单.xlsx"); file.setFileUrl("/api/files/public/local.xlsx");
        when(files.getById("local")).thenReturn(file);
        assertEquals(file.getFileUrl(), docs.view(doc).downloadUrl());
    }

    @Test void laterCardFailureRemovesUnreferencedUploadAfterRollback() {
        var uploaded = new FileVO();
        uploaded.setId("new-file");
        when(excel.build(snapshot)).thenReturn(new byte[]{1});
        when(files.uploadBytes(any(), any(), any())).thenReturn(uploaded);
        doAnswer(call -> {
            call.getArgument(0, ProcessingApplicationDocumentEntity.class).setId(6L);
            return 1;
        }).when(mapper).insert(any(ProcessingApplicationDocumentEntity.class));
        assertThrows(IllegalStateException.class, () -> outer.execute(tx -> {
            assertEquals("new-file", docs.ensure(app, "P2", snapshot).getFileId());
            throw new IllegalStateException("card creation failed");
        }));
        verify(files).linkFile("new-file", "10.22", 6L);
        verify(files).deleteById("new-file");
    }
}
