package com.yigongbao.module.basic.file.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.file.config.FileStorageProperties;
import com.yigongbao.module.basic.file.entity.FileDetail;
import com.yigongbao.module.basic.file.provider.FileUploadConfigProvider;
import org.dromara.x.file.storage.core.FileInfo;
import org.dromara.x.file.storage.core.FileStorageService;
import org.dromara.x.file.storage.core.file.FileWrapper;
import org.dromara.x.file.storage.core.platform.FileStorage;
import org.dromara.x.file.storage.core.upload.UploadPretreatment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TransactionalFileUploadTest {
    @Spy private ObjectMapper json = new ObjectMapper();
    @Mock private FilePartDetailService parts;
    @Mock private ObjectProvider<FileStorageService> storageProvider;
    @Spy @InjectMocks private FileRecorderService recorder;
    private final FileStorageService storageService = mock();
    private final FileStorage platform = mock();
    private final FileStorageProperties properties = mock();
    private FileServiceImpl service;

    @BeforeEach
    void useLibraryUploaderWithIsolatedStorage() {
        service = new FileServiceImpl(storageService, recorder, properties, mock(FileUploadConfigProvider.class), null, null);
        when(properties.getMaxFileSize()).thenReturn(1024L);
        FileWrapper wrapper = mock();
        when(wrapper.getName()).thenReturn("申请单.xlsx");
        var upload = new UploadPretreatment().setFileStorageService(storageService).setPlatform("local").setFileWrapper(wrapper);
        when(storageService.of(any())).thenReturn(upload);
        when(storageService.getFileStorage("local")).thenReturn(platform);
        when(storageService.getAspectList()).thenReturn(new CopyOnWriteArrayList<>());
        when(storageService.getFileRecorder()).thenReturn(recorder);
        doCallRealMethod().when(recorder).save(any(FileInfo.class));
        lenient().when(storageProvider.getObject()).thenReturn(storageService);
        lenient().when(storageService.getFileStorageVerify(any(FileInfo.class))).thenReturn(platform);
        when(platform.save(any(), any())).thenAnswer(call -> {
            FileInfo info = call.getArgument(0);
            info.setUrl("https://example.invalid/unique.xlsx").setFilename("unique.xlsx");
            return true;
        });
        lenient().when(platform.delete(any())).thenReturn(true);
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach void clearHooks() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void recorderFailureAfterPhysicalUploadCleansOnlyThatObjectOnRollback(boolean throwsException) {
        doAnswer(call -> {
            if (throwsException) throw new IllegalStateException("simulated insert failure");
            return false;
        }).when(recorder).save(any(FileDetail.class));

        assertThrows(BusinessException.class, () -> service.uploadTransactionalBytes(new byte[]{1}, "申请单.xlsx", "10.22"));

        var hooks = TransactionSynchronizationManager.getSynchronizations();
        assertEquals(1, hooks.size());
        verify(platform, never()).delete(any());
        hooks.getFirst().afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        var stored = ArgumentCaptor.forClass(FileInfo.class);
        var calls = inOrder(platform, recorder);
        calls.verify(platform).save(stored.capture(), any());
        calls.verify(recorder).save(any(FileDetail.class));
        calls.verify(platform).delete(same(stored.getValue()));
    }

    @Test
    void ordinaryUploadDoesNotRegisterBusinessRollbackCleanup() {
        var detail = new FileDetail();
        detail.setId("1");
        doAnswer(call -> {
            call.getArgument(0, FileDetail.class).setId("1");
            return true;
        }).when(recorder).save(any(FileDetail.class));
        doReturn(detail).when(recorder).getDetailById("1");

        service.uploadBytes(new byte[]{1}, "model.stl", "10.15");

        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
        verify(platform, never()).delete(any());
    }

    @Test
    void successfulMetadataInsertKeepsFileOnCommitAndCleansOnLaterBusinessRollback() {
        var detail = new FileDetail();
        detail.setId("1");
        doAnswer(call -> {
            FileDetail saved = call.getArgument(0);
            assertFalse(saved.getAttr() != null && saved.getAttr().contains("cleanupOnTransactionRollback"));
            saved.setId("1");
            return true;
        }).when(recorder).save(any(FileDetail.class));
        doReturn(detail).when(recorder).getDetailById("1");

        service.uploadTransactionalBytes(new byte[]{1}, "申请单.xlsx", "10.22");

        var hooks = TransactionSynchronizationManager.getSynchronizations();
        assertEquals(1, hooks.size());
        hooks.getFirst().afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        verify(platform, never()).delete(any());
        hooks.getFirst().afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(platform).delete(argThat(info -> "unique.xlsx".equals(info.getFilename())));
    }
}
