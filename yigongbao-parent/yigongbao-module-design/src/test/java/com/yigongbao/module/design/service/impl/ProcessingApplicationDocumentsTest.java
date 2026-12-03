package com.yigongbao.module.design.service.impl;

import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import com.yigongbao.module.design.helper.ProcessingApplicationExcelBuilder;
import com.yigongbao.module.design.helper.ProcessingApplicationSnapshot;
import com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessingApplicationDocumentsTest {
    private final com.yigongbao.common.entity.OrderMainEntity order = new com.yigongbao.common.entity.OrderMainEntity();
    private final ProcessingApplicationDocumentMapper mapper = mock();
    private final ProcessingApplicationExcelBuilder excel = mock();
    private final FileService files = mock();
    private final ProcessingApplicationSnapshot snapshot = new ProcessingApplicationSnapshot(
            new com.yigongbao.module.design.vo.ProcessingApplicationVO.Header("P1", null, null, null, null,
                    null, null, "测试患者", null, null, 0), null, null, null, java.util.List.of());
    private final ProcessingApplicationEntity app = new ProcessingApplicationEntity();
    private ProcessingApplicationDocuments docs;
    private TransactionTemplate outer;

    @BeforeEach void setup() {
        var db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:app_document");
        var transactions = new DataSourceTransactionManager(db);
        outer = new TransactionTemplate(transactions);
        docs = new ProcessingApplicationDocuments(mapper, files, excel);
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

    @Test void manualRevisionStoresOriginalMultipartWithoutReadingWorkbook() {
        var file = mock(org.springframework.web.multipart.MultipartFile.class);
        when(file.getOriginalFilename()).thenReturn("修订.XLSX");
        var upload = new FileVO();
        upload.setId("manual-file");
        when(files.uploadTransactionalFile(file, "10.22")).thenReturn(upload);
        var doc = docs.manual(app, file, "王工");
        assertEquals(2, doc.getRevision());
        assertEquals("MANUAL", doc.getSource());
        assertEquals("王工", doc.getOperatorName());
        assertEquals("manual-file", doc.getFileId());
        assertNotNull(doc.getGeneratedAt());
        verifyNoInteractions(excel);
        when(file.getOriginalFilename()).thenReturn("修订.xls");
        assertThrows(com.yigongbao.common.exception.BusinessException.class, () -> docs.manual(app, file, "王工"));
        verify(files, times(1)).uploadTransactionalFile(any(), any());
    }

    @Test void historyPreservesRevisionOrderingAndFileIdentity() {
        var generated = new ProcessingApplicationDocumentEntity();
        generated.setId(10L); generated.setRevision(1); generated.setFileId("first");
        var manual = new ProcessingApplicationDocumentEntity();
        manual.setId(11L); manual.setRevision(2); manual.setFileId("edited"); manual.setSource("MANUAL");
        when(mapper.selectList(any())).thenReturn(java.util.List.of(manual, generated));
        var first = new FileVO();
        first.setId("first"); first.setFileUrl("/first.xlsx");
        var edited = new FileVO();
        edited.setId("edited"); edited.setFileUrl("/edited.xlsx");
        when(files.listByIds(java.util.List.of("edited", "first"))).thenReturn(java.util.List.of(first, edited));
        var versions = docs.history(order, app);
        assertEquals(11L, versions.getFirst().documentId());
        assertEquals("MANUAL", versions.getFirst().source());
        assertEquals("/edited.xlsx", versions.getFirst().downloadUrl());
        assertEquals("GENERATED", versions.getLast().source());
        assertEquals("/first.xlsx", versions.getLast().previewUrl());
    }

    @Test void confirmingTwicePreservesTheOriginalConfirmation() {
        var doc = new ProcessingApplicationDocumentEntity();
        doc.setId(42L); doc.setRevision(2); doc.setFileId("edited");
        when(files.getById("edited")).thenReturn(new FileVO());
        when(mapper.updateById(doc)).thenReturn(1);
        assertFalse(docs.view(order, doc).confirmed());
        assertTrue(docs.confirm(order, doc).confirmed());
        var confirmedAt = doc.getConfirmedAt();
        assertNotNull(confirmedAt);
        assertTrue(docs.confirm(order, doc).confirmed());
        assertEquals(confirmedAt, doc.getConfirmedAt());
        verify(mapper).updateById(doc);
    }

    @Test void storageFailureCannotCreateDocument() {
        when(excel.build(snapshot)).thenReturn(new byte[]{1});
        when(files.uploadTransactionalBytes(any(), eq("测试患者-加工申请单.xlsx"), any())).thenThrow(new IllegalStateException("store unavailable"));
        assertThrows(IllegalStateException.class, () -> outer.execute(tx -> docs.ensure(app, "P2", snapshot)));
        verify(mapper, never()).insert(any(ProcessingApplicationDocumentEntity.class));
    }

    @Test void localStorageAlsoExposesADownloadAddress() {
        var doc = new ProcessingApplicationDocumentEntity();
        doc.setFileId("local"); doc.setId(7L); doc.setRevision(1);
        var file = new FileVO();
        file.setFileName("申请单.xlsx"); file.setFileUrl("/api/files/public/local.xlsx");
        when(files.getById("local")).thenReturn(file);
        assertEquals(file.getFileUrl(), docs.view(order, doc).downloadUrl());
    }

    @Test void uploadAndAssociationUseTheOuterTransaction() {
        var uploaded = new FileVO();
        uploaded.setId("new-file");
        when(excel.build(snapshot)).thenReturn(new byte[]{1});
        Object[] connectionHolder = new Object[1];
        var txManager = (DataSourceTransactionManager) outer.getTransactionManager();
        when(files.uploadTransactionalBytes(any(), any(), any())).thenAnswer(call -> {
            assertSame(connectionHolder[0], TransactionSynchronizationManager
                    .getResource(txManager.getDataSource()));
            return uploaded;
        });
        doAnswer(call -> {
            call.getArgument(0, ProcessingApplicationDocumentEntity.class).setId(6L);
            return 1;
        }).when(mapper).insert(any(ProcessingApplicationDocumentEntity.class));
        assertThrows(IllegalStateException.class, () -> outer.execute(tx -> {
            connectionHolder[0] = TransactionSynchronizationManager.getResource(txManager.getDataSource());
            assertNotNull(connectionHolder[0]);
            assertEquals("new-file", docs.ensure(app, "P2", snapshot).getFileId());
            throw new IllegalStateException("card creation failed");
        }));
        verify(files).linkFile("new-file", "10.22", 6L);
        verify(files, never()).deleteById(any());
    }

    @Test void concurrentPreviewsCompleteWithOneConnectionPerRequest() throws Exception {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:processing_preview_pool");
        config.setMaximumPoolSize(4);
        config.setConnectionTimeout(1000);
        try (var pool = new HikariDataSource(config); var workers = Executors.newFixedThreadPool(4)) {
            var tx = new TransactionTemplate(new DataSourceTransactionManager(pool));
            var jdbc = new JdbcTemplate(pool);
            var allInTransaction = new CyclicBarrier(4);
            when(excel.build(snapshot)).thenReturn(new byte[]{1});
            var file = new FileVO();
            file.setId("preview");
            when(files.uploadTransactionalBytes(any(), any(), any())).thenAnswer(call -> {
                assertEquals(1, jdbc.queryForObject("SELECT 1", Integer.class));
                return file;
            });
            when(files.getById("preview")).thenAnswer(call -> {
                assertEquals(1, jdbc.queryForObject("SELECT 1", Integer.class));
                return file;
            });
            var tasks = new ArrayList<Future<?>>();
            for (int i = 0; i < 4; i++) {
                tasks.add(workers.submit(() -> tx.executeWithoutResult(status -> {
                    try {
                        allInTransaction.await(5, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                    assertNotNull(docs.view(order, docs.ensure(app, "P2", snapshot)));
                })));
            }
            for (var task : tasks) task.get(10, TimeUnit.SECONDS);
        }
    }
}
