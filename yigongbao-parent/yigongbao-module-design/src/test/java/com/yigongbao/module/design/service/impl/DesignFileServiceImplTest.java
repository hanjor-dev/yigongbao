package com.yigongbao.module.design.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.conditions.update.LambdaUpdateChainWrapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.design.entity.DesignModelEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.service.DesignModelService;
import com.yigongbao.module.design.service.DesignPackageFileService;
import com.yigongbao.module.design.service.DesignPackageService;
import com.yigongbao.module.design.service.DesignProductService;
import com.yigongbao.module.design.service.DesignProductFileService;
import com.yigongbao.module.design.helper.DesignQueryHelper;
import com.yigongbao.module.design.vo.DesignModelVO;
import com.yigongbao.module.design.vo.DesignPackageVO;
import com.yigongbao.module.order.service.OrderMainService;
import com.yigongbao.module.system.config.service.ConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * DesignFileServiceImpl 单元测试
 *
 * @author hanjor
 * @date 2026-04-15
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DesignFileServiceImpl 单元测试")
class DesignFileServiceImplTest {

    @Mock
    private OrderMainService orderMainService;
    @Mock private com.yigongbao.module.design.service.DesignDocService designDocService;
    @Mock private ProcessingPackageData processingPackages;
    @Mock private com.yigongbao.module.order.mapper.OrderMainMapper orderMainMapper;

    @Mock
    private DesignPackageService packageService;

    @Mock
    private DesignPackageFileService packageFileService;

    @Mock
    private DesignModelService modelService;

    @Mock
    private DesignProductService productService;

    @Mock
    private DesignProductFileService productFileService;

    @Mock
    private FileService fileService;

    @Mock
    private CodeGeneratorService codeGeneratorService;

    @Mock
    private ConfigService configService;

    @Mock
    private DesignQueryHelper designQueryHelper;

    @InjectMocks
    private DesignFileServiceImpl designFileService;

    private OrderMainEntity designingOrder;
    private final Long orderId = 1L;
    private final Long designerId = 100L;

    @BeforeEach
    void setUp() {
        // 设计中状态的订单
        designingOrder = new OrderMainEntity();
        designingOrder.setId(orderId);
        designingOrder.setOrderCode("202604150001");
        designingOrder.setStatus(FlowStatusEnum.DESIGN_IN_PROGRESS.getValue());
        designingOrder.setDesignerId(designerId);
        doAnswer(invocation -> {
            OrderMainEntity current = orderMainService.getById(invocation.getArgument(0));
            if (current == null) throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
            if (!FlowStatusEnum.DESIGN_IN_PROGRESS.getValue().equals(current.getStatus())) {
                throw new BusinessException(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED);
            }
            return current;
        }).when(designQueryHelper).checkDesignPhase(anyLong());
        doAnswer(invocation -> {
            OrderMainEntity current = orderMainService.getById(invocation.getArgument(0));
            if (current == null) throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
            if (FlowStatusEnum.CANCELLED.getValue().equals(current.getStatus())) {
                throw new BusinessException(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED);
            }
            return current;
        }).when(designQueryHelper).checkDesignAttachmentMutation(anyLong());
        doAnswer(invocation -> {
            OrderMainEntity current = invocation.getArgument(0);
            if (!designerId.equals(StpUtil.getLoginIdAsLong())) {
                throw new BusinessException(ErrorCodeEnum.DESIGN_OPERATOR_NOT_ALLOWED);
            }
            return null;
        }).when(designQueryHelper).checkIsAssignedDesigner(any());
    }

    @Test
    void issuedNonMedicalPackageCannotBeRemoved() {
        designingOrder.setOrderType(2);
        designingOrder.setNeedsPhysicalDelivery(1);
        var pack = new DesignPackageEntity();
        pack.setId(7L);
        pack.setOrderId(orderId);
        when(orderMainService.getById(orderId)).thenReturn(designingOrder);
        doNothing().when(designQueryHelper).checkIsAssignedDesigner(designingOrder);
        when(packageService.getById(7L)).thenReturn(pack);
        doThrow(new BusinessException("已归档")).when(processingPackages).removeDraft(7L);
        assertThrows(BusinessException.class, () -> designFileService.deletePackage(orderId, 7L));
        verify(processingPackages).removeDraft(7L);
        verify(packageService, never()).removeById(7L);
        verifyNoInteractions(fileService);
    }

    @Nested
    @DisplayName("uploadPackage 测试")
    class UploadPackageTest {

        @Test
        @DisplayName("不支持的压缩包格式抛出异常")
        void shouldThrowExceptionForUnsupportedFormat() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);

                MockMultipartFile file = new MockMultipartFile(
                        "file", "test.tar", "application/x-tar", new byte[10]);

                BusinessException exception = assertThrows(BusinessException.class,
                        () -> designFileService.uploadPackage(orderId, file));

                assertEquals(ErrorCodeEnum.DESIGN_ARCHIVE_FORMAT_NOT_SUPPORTED.getCode(), exception.getCode());
            }
        }
    }

    @Nested
    @DisplayName("deletePackage 测试")
    class DeletePackageTest {

        @Test
        @DisplayName("数据包不存在抛出异常")
        void shouldThrowExceptionWhenPackageNotFound() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);
                when(packageService.getById(999L)).thenReturn(null);

                BusinessException exception = assertThrows(BusinessException.class,
                        () -> designFileService.deletePackage(orderId, 999L));

                assertEquals(ErrorCodeEnum.DESIGN_PACKAGE_NOT_FOUND.getCode(), exception.getCode());
            }
        }
    }

    @Nested
    @DisplayName("linkModels 测试")
    class LinkModelsTest {

        @Test
        @DisplayName("成功批量关联可视化模型")
        void shouldLinkModelsSuccessfully() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);

                List<String> fileIds = List.of("file-1", "file-2");

                FileVO fileVO1 = new FileVO();
                fileVO1.setId("file-1");
                fileVO1.setBizType("10.6");
                fileVO1.setFileName("model1.stl");
                fileVO1.setFileExt("stl");

                FileVO fileVO2 = new FileVO();
                fileVO2.setId("file-2");
                fileVO2.setBizType("10.6");
                fileVO2.setFileName("model2.stl");
                fileVO2.setFileExt("stl");

                when(fileService.listByIds(fileIds)).thenReturn(List.of(fileVO1, fileVO2));
                when(fileService.linkFile(anyString(), eq("10.6"), eq(orderId))).thenAnswer(inv -> {
                    String fid = inv.getArgument(0);
                    return "file-1".equals(fid) ? fileVO1 : fileVO2;
                });

                when(modelService.save(any(DesignModelEntity.class))).thenAnswer(invocation -> {
                    DesignModelEntity entity = invocation.getArgument(0);
                    entity.setId(System.currentTimeMillis());
                    entity.setCreateTime(LocalDateTime.now());
                    return true;
                });

                List<DesignModelVO> results = designFileService.linkModels(orderId, fileIds);

                assertEquals(2, results.size());
                verify(modelService).saveBatch(anyList());
                verify(fileService, times(2)).linkFile(anyString(), eq("10.6"), eq(orderId));
                verify(orderMainService, never()).lambdaUpdate();
            }
        }

        @Test
        @DisplayName("设计完成后追加模型可以覆盖订单原有备注")
        void shouldLinkModelsAfterDesignCompleted() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                designingOrder.setStatus(FlowStatusEnum.PENDING_PRINT.getValue());
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);

                FileVO fileVO = new FileVO();
                fileVO.setId("late-model");
                fileVO.setBizType("10.6");
                when(fileService.listByIds(List.of("late-model"))).thenReturn(List.of(fileVO));
                when(fileService.linkFile(eq("late-model"), eq("10.6"), eq(orderId))).thenReturn(fileVO);
                when(modelService.saveBatch(anyList())).thenReturn(true);

                designingOrder.setVisualModelRemark("原有备注");
                LambdaUpdateChainWrapper<OrderMainEntity> update = mock(LambdaUpdateChainWrapper.class);
                when(orderMainService.lambdaUpdate()).thenReturn(update);
                when(update.eq(any(), eq(orderId))).thenReturn(update);
                when(update.set(any(), eq("更新后的备注"))).thenReturn(update);
                when(update.update()).thenReturn(true);

                assertEquals(1, designFileService.linkModels(orderId, List.of("late-model"), "  更新后的备注  ").size());
                verify(update).eq(argThat(field -> orderId.equals(field.apply(designingOrder))), eq(orderId));
                verify(update).set(argThat(field -> "原有备注".equals(field.apply(designingOrder))), eq("更新后的备注"));
                verify(update).update();
                verify(fileService).linkFile("late-model", "10.6", orderId);
            }
        }

        @Test
        @DisplayName("模型文件类型不匹配时拒绝关联")
        void shouldRejectWrongModelBizType() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);
                FileVO fileVO = new FileVO();
                fileVO.setId("report-file");
                fileVO.setBizType("10.5");
                when(fileService.listByIds(List.of("report-file"))).thenReturn(List.of(fileVO));

                BusinessException exception = assertThrows(BusinessException.class,
                        () -> designFileService.linkModels(orderId, List.of("report-file")));

                assertEquals(ErrorCodeEnum.ATTACHMENT_TYPE_NOT_ALLOWED.getCode(), exception.getCode());
                verify(fileService, never()).linkFile(anyString(), anyString(), anyLong());
            }
        }

        @Test
        @DisplayName("部分文件不存在抛出异常")
        void shouldThrowExceptionWhenSomeFilesNotFound() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);

                List<String> fileIds = List.of("file-1", "not-exist");

                FileVO fileVO1 = new FileVO();
                fileVO1.setId("file-1");
                when(fileService.listByIds(fileIds)).thenReturn(List.of(fileVO1)); // 只返回1个

                BusinessException exception = assertThrows(BusinessException.class,
                        () -> designFileService.linkModels(orderId, fileIds));

                assertEquals(ErrorCodeEnum.ATTACHMENT_NOT_FOUND.getCode(), exception.getCode());
            }
        }

        @Test
        @DisplayName("空模型文件列表抛出参数异常")
        void shouldRejectEmptyModelFileList() {
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> designFileService.linkModels(orderId, Collections.emptyList()));

            assertEquals(ErrorCodeEnum.INVALID_PARAMETER.getCode(), exception.getCode());
            verifyNoInteractions(orderMainService, fileService, modelService);
        }
    }

    @Nested
    @DisplayName("deleteModel 测试")
    class DeleteModelTest {

        @Test
        @DisplayName("成功删除可视化模型")
        void shouldDeleteModelSuccessfully() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);

                DesignModelEntity modelEntity = new DesignModelEntity();
                modelEntity.setId(1L);
                modelEntity.setOrderId(orderId);
                modelEntity.setFileId("file-456");
                when(modelService.getById(1L)).thenReturn(modelEntity);

                designFileService.deleteModel(orderId, 1L);

                verify(modelService).removeById(1L);
                verify(fileService).deleteById("file-456");
            }
        }

        @Test
        @DisplayName("模型不存在抛出异常")
        void shouldThrowExceptionWhenModelNotFound() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);
                when(modelService.getById(999L)).thenReturn(null);

                BusinessException exception = assertThrows(BusinessException.class,
                        () -> designFileService.deleteModel(orderId, 999L));

                assertEquals(ErrorCodeEnum.DESIGN_MODEL_NOT_FOUND.getCode(), exception.getCode());
            }
        }
    }

    @Nested
    @DisplayName("linkReport 测试")
    class LinkReportTest {

        @Test
        @DisplayName("成功关联设计报告")
        void shouldLinkReportSuccessfully() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);

                when(fileService.listByBiz("10.5", orderId)).thenReturn(Collections.emptyList());

                FileVO fileVO = new FileVO();
                fileVO.setId("file-789");
                fileVO.setBizType("10.5");
                fileVO.setFileName("report.pdf");
                when(fileService.getById("file-789")).thenReturn(fileVO);
                when(fileService.linkFile(eq("file-789"), eq("10.5"), eq(orderId))).thenReturn(fileVO);

                when(fileService.listByIds(List.of("file-789"))).thenReturn(List.of(fileVO));
                FileVO result = designFileService.linkReport(orderId, List.of("file-789")).get(0);

                assertNotNull(result);
                assertEquals("file-789", result.getId());
                verify(fileService).linkFile(eq("file-789"), eq("10.5"), eq(orderId));
            }
        }

        @Test
        @DisplayName("一次追加多个报告且不删除既有报告")
        void shouldAppendMultipleReports() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);

                FileVO report1 = new FileVO();
                report1.setId("report-1");
                report1.setBizType("10.5");
                FileVO report2 = new FileVO();
                report2.setId("report-2");
                report2.setBizType("10.5");
                when(fileService.listByIds(List.of("report-1", "report-2")))
                        .thenReturn(List.of(report1, report2));
                when(fileService.listByBiz("10.5", orderId)).thenReturn(Collections.emptyList());
                when(fileService.linkFile(anyString(), eq("10.5"), eq(orderId)))
                        .thenAnswer(invocation -> "report-1".equals(invocation.getArgument(0)) ? report1 : report2);

                List<FileVO> result = designFileService.linkReport(orderId, List.of("report-1", "report-2"));

                assertEquals(List.of("report-1", "report-2"), result.stream().map(FileVO::getId).toList());
                verify(fileService, times(2)).linkFile(anyString(), eq("10.5"), eq(orderId));
                verify(fileService, never()).deleteById(anyString());
            }
        }

        @Test
        @DisplayName("报告关联失败时清理未关联孤儿文件")
        void shouldCleanupOrphanReportsWhenLinkFails() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);
                FileVO report1 = new FileVO();
                report1.setId("report-1");
                report1.setBizType("10.5");
                FileVO report2 = new FileVO();
                report2.setId("report-2");
                report2.setBizType("10.5");
                when(fileService.listByIds(List.of("report-1", "report-2")))
                        .thenReturn(List.of(report1, report2));
                when(fileService.listByBiz("10.5", orderId)).thenReturn(Collections.emptyList());
                when(fileService.linkFile("report-1", "10.5", orderId)).thenReturn(report1);
                when(fileService.linkFile("report-2", "10.5", orderId))
                        .thenThrow(new BusinessException(ErrorCodeEnum.ATTACHMENT_UPLOAD_FAILED));

                assertThrows(BusinessException.class,
                        () -> designFileService.linkReport(orderId, List.of("report-1", "report-2")));

                verify(fileService).deleteByIdAfterAssociationFailure("report-1");
                verify(fileService).deleteByIdAfterAssociationFailure("report-2");
            }
        }

        @Test
        @DisplayName("关联新报告时保留旧报告")
        void shouldKeepOldReportWhenLinkNew() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);

                FileVO oldReport = new FileVO();
                oldReport.setId("old-file");
                oldReport.setBizType("10.5");
                oldReport.setBizId(orderId);
                when(fileService.listByBiz("10.5", orderId)).thenReturn(List.of(oldReport));

                FileVO newFileVO = new FileVO();
                newFileVO.setId("new-file");
                newFileVO.setBizType("10.5");
                when(fileService.getById("new-file")).thenReturn(newFileVO);
                when(fileService.listByIds(List.of("new-file"))).thenReturn(List.of(newFileVO));
                when(fileService.linkFile(eq("new-file"), eq("10.5"), eq(orderId))).thenReturn(newFileVO);

                designFileService.linkReport(orderId, List.of("new-file"));

                verify(fileService, never()).deleteById("old-file");
                verify(fileService).linkFile(eq("new-file"), eq("10.5"), eq(orderId));
            }
        }

        @Test
        @DisplayName("文件不存在抛出异常")
        void shouldThrowExceptionWhenFileNotFound() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);
                when(fileService.listByIds(List.of("not-exist"))).thenReturn(Collections.emptyList());

                BusinessException exception = assertThrows(BusinessException.class,
                        () -> designFileService.linkReport(orderId, List.of("not-exist")));

                assertEquals(ErrorCodeEnum.ATTACHMENT_NOT_FOUND.getCode(), exception.getCode());
            }
        }

        @Test
        @DisplayName("空报告文件列表抛出参数异常")
        void shouldRejectEmptyReportFileList() {
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> designFileService.linkReport(orderId, null));

            assertEquals(ErrorCodeEnum.INVALID_PARAMETER.getCode(), exception.getCode());
            verifyNoInteractions(orderMainService, fileService);
        }
    }

    @Nested
    @DisplayName("权限校验测试")
    class PermissionTest {

        @Test
        @DisplayName("订单不存在抛出异常")
        void shouldThrowExceptionWhenOrderNotFound() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);
                when(orderMainService.getById(999L)).thenReturn(null);

                MockMultipartFile file = new MockMultipartFile(
                        "file", "test.zip", "application/zip", new byte[10]);

                BusinessException exception = assertThrows(BusinessException.class,
                        () -> designFileService.uploadPackage(999L, file));

                assertEquals(ErrorCodeEnum.ORDER_NOT_FOUND.getCode(), exception.getCode());
            }
        }

        @Test
        @DisplayName("订单不在设计阶段抛出异常")
        void shouldThrowExceptionWhenNotInDesignPhase() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(designerId);

                OrderMainEntity orderInPrint = new OrderMainEntity();
                orderInPrint.setId(orderId);
                orderInPrint.setStatus(FlowStatusEnum.PENDING_PRINT.getValue());
                orderInPrint.setDesignerId(designerId);
                when(orderMainService.getById(orderId)).thenReturn(orderInPrint);

                MockMultipartFile file = new MockMultipartFile(
                        "file", "test.zip", "application/zip", new byte[10]);

                BusinessException exception = assertThrows(BusinessException.class,
                        () -> designFileService.uploadPackage(orderId, file));

                assertEquals(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED.getCode(), exception.getCode());
            }
        }

        @Test
        @DisplayName("非设计师操作抛出异常")
        void shouldThrowExceptionWhenNotDesigner() {
            try (MockedStatic<StpUtil> stpUtilMock = mockStatic(StpUtil.class)) {
                Long otherUserId = 999L;
                stpUtilMock.when(StpUtil::getLoginIdAsLong).thenReturn(otherUserId);
                when(orderMainService.getById(orderId)).thenReturn(designingOrder);

                MockMultipartFile file = new MockMultipartFile(
                        "file", "test.zip", "application/zip", new byte[10]);

                BusinessException exception = assertThrows(BusinessException.class,
                        () -> designFileService.uploadPackage(orderId, file));

                assertEquals(ErrorCodeEnum.DESIGN_OPERATOR_NOT_ALLOWED.getCode(), exception.getCode());
            }
        }
    }

    @Nested
    @DisplayName("listPackages 测试")
    class ListPackagesTest {

        @Test
        @DisplayName("返回空列表当无数据包")
        void shouldReturnEmptyListWhenNoPackages() {
            when(packageService.list(any(Wrapper.class)))
                    .thenReturn(Collections.emptyList());

            List<DesignPackageVO> result = designFileService.listPackages(orderId);

            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("订单详情内部查询不重复执行设计师权限校验")
        void orderDetailQueryShouldSkipDesignScopeCheck() {
            when(packageService.list(any(Wrapper.class)))
                    .thenReturn(Collections.emptyList());

            List<DesignPackageVO> result = designFileService.listPackagesForOrderDetail(orderId);

            assertTrue(result.isEmpty());
            verifyNoInteractions(designQueryHelper);
        }

        @Test
        @DisplayName("数据包返回虚拟单号并保留原订单流水号")
        void packageListContainsPublicOrderCode() {
            designingOrder.setPublicOrderCode("YGABC123456");
            DesignPackageEntity entity = new DesignPackageEntity();
            entity.setId(10L);
            entity.setOrderId(orderId);
            entity.setOrderCode("ORD-001");
            entity.setPackageSeq(1);
            when(orderMainService.getById(orderId)).thenReturn(designingOrder);
            when(packageService.list(any(Wrapper.class))).thenReturn(List.of(entity));
            when(packageFileService.list(any(Wrapper.class))).thenReturn(Collections.emptyList());
            when(productFileService.getFilledPackageFileIds(anyList())).thenReturn(Collections.emptySet());
            when(fileService.generateDownloadUrls(anyList())).thenReturn(Collections.emptyList());

            List<DesignPackageVO> result = designFileService.listPackagesForOrderDetail(orderId);

            assertEquals("ORD-001", result.get(0).getOrderCode());
            assertEquals("YGABC123456", result.get(0).getPublicOrderCode());
        }
    }

    /**
     * 创建测试用的 ZIP 文件
     */
    private byte[] createTestZip(List<String> fileNames) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (String fileName : fileNames) {
                ZipEntry entry = new ZipEntry(fileName);
                zos.putNextEntry(entry);
                zos.write(("content of " + fileName).getBytes());
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }
}
