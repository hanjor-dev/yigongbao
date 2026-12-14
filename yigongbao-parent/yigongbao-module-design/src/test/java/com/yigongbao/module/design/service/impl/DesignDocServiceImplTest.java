package com.yigongbao.module.design.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.constant.StatusConstants;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.SystemConfigKeyEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.design.entity.DesignDrawingEntity;
import com.yigongbao.module.design.entity.DesignInstructionEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignPackageBatchEntity;
import com.yigongbao.module.design.entity.DesignProductEntity;
import com.yigongbao.module.design.entity.DesignProductFileEntity;
import com.yigongbao.module.design.helper.DrawingExcelBuilder;
import com.yigongbao.module.design.helper.InstructionExcelBuilder;
import com.yigongbao.module.design.helper.DesignQueryHelper;
import com.yigongbao.module.design.mapper.DesignProductMapper;
import com.yigongbao.module.design.mapper.DesignPackageFileScreenshotMapper;
import com.yigongbao.module.design.service.DesignDrawingService;
import com.yigongbao.module.design.service.DesignInstructionService;
import com.yigongbao.module.design.service.DesignPackageService;
import com.yigongbao.module.design.service.DesignPackageBatchService;
import com.yigongbao.module.design.service.DesignProductFileService;
import com.yigongbao.module.design.service.DesignProductService;
import com.yigongbao.module.design.service.DesignScreenshotService;
import com.yigongbao.module.design.vo.DocItemVO;
import com.yigongbao.module.order.service.OrderMainService;
import com.yigongbao.module.system.config.service.ConfigService;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * DesignDocServiceImpl 单元测试
 * <p>
 * 测试重点：
 * 1. ensureInstruction/ensureDrawing 的按需生成决策（4种场景）
 * 2. downloadInstruction/downloadDrawing（线下模式）
 * 3. getInstructionPreviewUrl/getDrawingPreviewUrl（在线模式）
 * 4. uploadRevised 自动确认
 * 5. confirm 手动确认
 * </p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DesignDocServiceImpl 单元测试")
class DesignDocServiceImplTest {

    @BeforeAll
    static void initLambdaMetadata() {
        Configuration configuration = new Configuration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, DesignPackageEntity.class);
        TableInfoHelper.initTableInfo(assistant, DesignProductEntity.class);
        TableInfoHelper.initTableInfo(assistant, DesignDrawingEntity.class);
    }

    @Mock private OrderMainService orderMainService;
    @Mock private com.yigongbao.module.order.mapper.OrderMainMapper orderMainMapper;
    @Mock private DesignPackageService packageService;
    @Mock private DesignPackageBatchService packageBatchService;
    @Mock private DesignProductService productService;
    @Mock private DesignProductMapper designProductMapper;
    @Mock private DesignInstructionService instructionService;
    @Mock private DesignDrawingService drawingService;
    @Mock private InstructionExcelBuilder instructionBuilder;
    @Mock private DrawingExcelBuilder drawingBuilder;
    @Mock private CodeGeneratorService codeGeneratorService;
    @Mock private FileService fileService;
    @Mock private DesignProductFileService productFileService;
    @Mock private DesignScreenshotService screenshotService;
    @Mock private DesignQueryHelper designQueryHelper;
    @Mock private DesignPackageFileScreenshotMapper screenshotMapper;
    @Mock private ConfigService configService;
    @Mock private TransactionTemplate transactionTemplate;

    @Mock private com.yigongbao.module.design.mapper.DesignPackageMapper associations;

    @Mock private com.yigongbao.module.order.mapper.OrderModificationApplyMapper modifications;

    @InjectMocks
    private DesignDocServiceImpl docService;

    private static final Long ORDER_ID = 1L;
    private static final Long PACKAGE_ID = 10L;
    private static final Long USER_ID = 100L;

    private OrderMainEntity order;
    private DesignPackageEntity pkg;
    private FileVO mockFileVO;

    @BeforeEach
    void setUp() throws Exception {
        var qualification = new com.yigongbao.module.design.helper.PackageProductionQualifications(
                mock(com.yigongbao.module.system.org.mapper.OrgMapper.class), associations, modifications);
        org.springframework.test.util.ReflectionTestUtils.setField(docService, "qualifications", qualification);
        when(associations.selectAssociatedType(any(), any())).thenReturn(1);

        doNothing().when(designQueryHelper).checkIsAssignedDesigner(any());
        when(transactionTemplate.execute(any(TransactionCallback.class))).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        when(screenshotMapper.getLatestUpdateTime(anyLong())).thenReturn(null);
        when(configService.getConfigValue(SystemConfigKeyEnum.IMAGING_VIEWER_BASE_URL.getKey()))
                .thenReturn("http://viewer/#/aiView");
        FileVO qrFileVO = new FileVO();
        qrFileVO.setId("qr-file-001");
        qrFileVO.setFileUrl("http://storage/test-qr.png");
        when(fileService.listByBiz(eq("10.21"), anyLong())).thenReturn(List.of(qrFileVO));
        String payload = java.util.Base64.getEncoder().encodeToString("{\"paths\":\"/api/imaging/v1/stl-list\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String target = "http://view.yigongbao.com.cn:8080/#/aiView?kv=" + payload + "&orderId=" + ORDER_ID;
        var original = new java.io.ByteArrayOutputStream();
        com.google.zxing.client.j2se.MatrixToImageWriter.writeToStream(
                new com.google.zxing.qrcode.QRCodeWriter().encode(target, com.google.zxing.BarcodeFormat.QR_CODE, 256, 256), "PNG", original);
        doReturn(original.toByteArray()).when(fileService).downloadToBytes("qr-file-001");
        order = new OrderMainEntity();
        order.setId(ORDER_ID);
        order.setOrderType(1);
        order.setStatus(FlowStatusEnum.DESIGN_IN_PROGRESS.getValue());
        order.setDesignerId(USER_ID);
        order.setOrderCode("ORD-001");
        order.setPublicOrderCode("PUBLIC-01");
        order.setPatientName("零五");
        when(designQueryHelper.checkDesignPhase(ORDER_ID)).thenReturn(order);

        pkg = new DesignPackageEntity();
        pkg.setId(PACKAGE_ID);
        pkg.setOrderId(ORDER_ID);
        pkg.setPackageCode("ORD-001-001");
        pkg.setPackageSeq(1);
        pkg.setUpdateTime(LocalDateTime.now().minusDays(1));
        when(packageService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(pkg);

        mockFileVO = new FileVO();
        mockFileVO.setId("file-001");
        mockFileVO.setFileUrl("http://storage/test.xlsx");
    }

    @Test
    void protectedMedicalPackageCannotGenerateMissingInstructionDuringDesign() {
        order.setNeedsPhysicalDelivery(0);
        when(orderMainService.getById(ORDER_ID)).thenReturn(order);
        when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
        when(modifications.isProtectedPrintPackage(ORDER_ID, PACKAGE_ID)).thenReturn(true);
        assertThrows(BusinessException.class, () -> docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID));
        verify(instructionService).getLatestVersion(PACKAGE_ID);
        verifyNoInteractions(instructionBuilder);
    }

    @Test
    void oldPreviewCannotConfirmOrUploadOverRegeneratedInstruction() {
        when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
        var instruction = new DesignInstructionEntity();
        instruction.setId(9L);
        instruction.setPackageId(PACKAGE_ID);
        instruction.setTemplateFileId("new-file");
        instruction.setGenerateTime(LocalDateTime.now());
        when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(instruction);
        var error = assertThrows(BusinessException.class, () ->
                docService.confirmReviewedFile(ORDER_ID, PACKAGE_ID, null, 9L, null, false, "old-file"));
        assertTrue(error.getMessage().contains("重新预览"));
        assertThrows(BusinessException.class, () -> docService.uploadReviewedRevision(ORDER_ID, PACKAGE_ID,
                null, 9L, null, false, "old-file", mock(org.springframework.web.multipart.MultipartFile.class)));
        instruction.setSourceStale(1);
        assertThrows(BusinessException.class, () ->
                docService.confirmReviewedFile(ORDER_ID, PACKAGE_ID, null, 9L, null, false, "new-file"));
        verify(instructionService, never()).updateById(any(DesignInstructionEntity.class));
    }

    @Test
    void medicalDocumentGenerationAndHistoricalReadsRespectThePackageRoute() {
        order.setOrderType(1);
        when(associations.selectAssociatedType(ORDER_ID, PACKAGE_ID)).thenReturn(2);
        when(orderMainService.getById(ORDER_ID)).thenReturn(order);
        when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
        var instruction = new DesignInstructionEntity();
        instruction.setId(9L);
        instruction.setPackageId(PACKAGE_ID);
        instruction.setTemplateFileId("old-doc");
        when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(instruction);
        assertEquals(9L, docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID).getId());
        assertThrows(BusinessException.class, () -> docService.confirmInstruction(ORDER_ID, PACKAGE_ID, 9L));
        verify(instructionService, never()).updateById(any(DesignInstructionEntity.class));

        order.setOrderType(2);
        assertEquals(9L, docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID).getId());
        verify(fileService, never()).uploadBytes(any(), any(), any());
    }

    @Test
    void reopenedOrderKeepsOriginalMedicalDocumentsReadOnlyDuringPostProductionAppend() {
        order.setOrderType(2);
        when(associations.selectAssociatedType(ORDER_ID, PACKAGE_ID)).thenReturn(1);
        when(orderMainService.getById(ORDER_ID)).thenReturn(order);
        when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
        var append = new DesignPackageBatchEntity();
        append.setSourceOrderStatus(3010);
        when(packageBatchService.findUnfinished(ORDER_ID)).thenReturn(append);
        var existing = new DesignInstructionEntity();
        existing.setId(11L);
        when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(existing);
        assertEquals(11L, docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID).getId());
        assertThrows(BusinessException.class, () -> docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID));
        verify(fileService, never()).uploadBytes(any(), any(), any());
    }

    @Test
    void designScreenshotRejectsAnotherOrderAndProcessingRoute() {
        when(orderMainService.getById(ORDER_ID)).thenReturn(order);
        when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
        pkg.setOrderId(999L);
        assertThrows(BusinessException.class, () -> docService.getScreenshot(ORDER_ID, PACKAGE_ID, null, 47L));
        pkg.setOrderId(ORDER_ID);
        when(associations.selectAssociatedType(ORDER_ID, PACKAGE_ID)).thenReturn(2);
        assertThrows(BusinessException.class, () -> docService.saveScreenshot(ORDER_ID, PACKAGE_ID, null, 47L, null));
        verifyNoInteractions(screenshotService);
    }

    @Test
    void screenshotRequiresSavedMedicalPrintRows() {
        when(orderMainService.getById(ORDER_ID)).thenReturn(order);
        when(productService.countByPackageId(PACKAGE_ID)).thenReturn(0L);
        assertThrows(BusinessException.class, () -> docService.saveScreenshot(ORDER_ID, PACKAGE_ID, null, 47L, null));
        verifyNoInteractions(screenshotService);
    }

    @Test
    void listDrawingVersions_validatesContextAndMapsVersionEntities() {
        DesignDrawingEntity drawing = new DesignDrawingEntity();
        drawing.setId(5L);
        drawing.setPackageId(PACKAGE_ID);
        drawing.setVersion("A/1");
        drawing.setVersionSeq(1);
        drawing.setSourceType(StatusConstants.SOURCE_TYPE_AUTO);
        drawing.setRevisedFileId("old-revision");
        drawing.setRevisedFileUrl("https://storage/revision");
        FileVO revision = new FileVO();
        revision.setId("old-revision");
        revision.setFileType("application/pdf");
        when(fileService.listByIds(List.of("old-revision"))).thenReturn(List.of(revision));
        drawing.setTemplateFileId("drawing-1");
        drawing.setTemplateFileUrl("http://storage/drawing.xlsx");
        drawing.setIsConfirmed(1);
        when(orderMainService.getById(ORDER_ID)).thenReturn(order);
        when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
        when(drawingService.listVersions(PACKAGE_ID)).thenReturn(List.of(drawing));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);
            var versions = docService.listDrawingVersions(ORDER_ID, PACKAGE_ID);

            assertEquals(1, versions.size());
            assertEquals("A/1", versions.get(0).getVersion());
            assertEquals("drawing-1", versions.get(0).getTemplateFileId());
            assertEquals(Boolean.TRUE, versions.get(0).getTemplateWorkbook());
            assertEquals(Boolean.FALSE, versions.get(0).getRevisedWorkbook());
        }
    }

    @Test
    void listDrawingVersionsKeepsTheOtherDocumentWhenOneRegistrationIsMissing() {
        String template = "https://storage/ORD-001/template.xlsx";
        String revision = "https://storage/ORD-001/revision.pdf";
        var drawing = drawing(PACKAGE_ID, "17.1", 5L, 1);
        drawing.setTemplateFileId("obsolete");
        drawing.setTemplateFileUrl(template);
        drawing.setRevisedFileId(null);
        drawing.setRevisedFileUrl(revision);
        var file = new FileVO();
        file.setId("registered-revision");
        file.setFileName("ORD-001-revision.pdf");
        file.setFileType("application/pdf");
        when(orderMainService.getById(ORDER_ID)).thenReturn(order);
        when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
        when(drawingService.listVersions(PACKAGE_ID)).thenReturn(List.of(drawing));
        when(fileService.getMetadataByUrl(revision)).thenReturn(file);
        when(fileService.listByIds(List.of(file.getId()))).thenReturn(List.of(file));
        when(fileService.createDisplayPreviewUrl(file.getId(), revision, "PUBLIC-01-revision.pdf", false))
                .thenReturn("/preview/revision");
        when(fileService.createDisplayUrl(file.getId(), revision, "PUBLIC-01-revision.pdf"))
                .thenReturn("/download/revision");
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);
            var version = docService.listDrawingVersions(ORDER_ID, PACKAGE_ID).get(0);
            assertNull(version.getTemplateFileUrl());
            assertNull(version.getTemplateFileId());
            assertEquals(file.getId(), version.getRevisedFileId());
            assertEquals("/preview/revision", version.getRevisedFileUrl());
            assertEquals("/download/revision", version.getRevisedDownloadUrl());
            assertEquals(Boolean.FALSE, version.getRevisedWorkbook());
        }
    }

    @Nested
    @DisplayName("getLatestDrawingGroups")
    class GetLatestDrawingGroups {

        @Test
        @DisplayName("已有分类产品时只返回当前分类图纸")
        void filtersLegacyAndRemovedCategories() {
            DesignProductEntity modelProduct = product(PACKAGE_ID, "17.1");
            DesignProductEntity guideProduct = product(PACKAGE_ID, "17.2");
            when(productService.list(any(LambdaQueryWrapper.class)))
                    .thenReturn(List.of(modelProduct, guideProduct));
            when(drawingService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(
                    drawing(PACKAGE_ID, "17.3", 4L, 4),
                    drawing(PACKAGE_ID, null, 3L, 3),
                    drawing(PACKAGE_ID, "17.1", 2L, 2),
                    drawing(PACKAGE_ID, "17.2", 1L, 1)));

            Map<Long, List<com.yigongbao.module.design.vo.DesignDocVersionVO>> result =
                    docService.getLatestDrawingGroups(List.of(PACKAGE_ID));

            Set<String> categories = result.get(PACKAGE_ID).stream()
                    .map(com.yigongbao.module.design.vo.DesignDocVersionVO::getProductCategory)
                    .collect(Collectors.toSet());
            assertEquals(Set.of("17.1", "17.2"), categories);
            assertEquals(2, result.get(PACKAGE_ID).size());

            ArgumentCaptor<LambdaQueryWrapper<DesignDrawingEntity>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
            verify(drawingService).list(queryCaptor.capture());
            String sqlSegment = queryCaptor.getValue().getSqlSegment();
            assertTrue(sqlSegment.contains("isDeleted"), sqlSegment);
            assertTrue(sqlSegment.contains("versionSeq"), sqlSegment);
            assertTrue(sqlSegment.toUpperCase().contains("ORDER BY"), sqlSegment);
        }

        @Test
        @DisplayName("空白产品分类按历史无分类数据处理")
        void blankProductCategory_usesLegacyNullCategoryDrawing() {
            when(productService.list(any(LambdaQueryWrapper.class)))
                    .thenReturn(List.of(product(PACKAGE_ID, " ")));
            when(drawingService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(
                    drawing(PACKAGE_ID, " ", 2L, 2),
                    drawing(PACKAGE_ID, null, 1L, 1)));

            Map<Long, List<com.yigongbao.module.design.vo.DesignDocVersionVO>> result =
                    docService.getLatestDrawingGroups(List.of(PACKAGE_ID));

            assertEquals(1, result.get(PACKAGE_ID).size());
            assertNull(result.get(PACKAGE_ID).get(0).getProductCategory());
        }

        @Test
        @DisplayName("纯历史产品只返回空分类图纸")
        void legacyPackageKeepsOnlyLegacyDrawing() {
            when(productService.list(any(LambdaQueryWrapper.class)))
                    .thenReturn(List.of(product(PACKAGE_ID, null)));
            when(drawingService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(
                    drawing(PACKAGE_ID, "17.1", 2L, 2),
                    drawing(PACKAGE_ID, null, 1L, 1)));

            Map<Long, List<com.yigongbao.module.design.vo.DesignDocVersionVO>> result =
                    docService.getLatestDrawingGroups(List.of(PACKAGE_ID));

            assertEquals(1, result.get(PACKAGE_ID).size());
            assertNull(result.get(PACKAGE_ID).get(0).getProductCategory());

            var frozen = docService.getLatestDrawingGroups(List.of(PACKAGE_ID), Set.of(PACKAGE_ID));
            assertEquals(2, frozen.get(PACKAGE_ID).size());
            assertTrue(frozen.get(PACKAGE_ID).stream().anyMatch(doc -> "17.1".equals(doc.getProductCategory())));
        }
    }

    private DesignProductEntity product(Long packageId, String category) {
        DesignProductEntity product = new DesignProductEntity();
        product.setPackageId(packageId);
        product.setProductCategory(category);
        return product;
    }

    private DesignDrawingEntity drawing(Long packageId, String category, Long id, int versionSeq) {
        DesignDrawingEntity drawing = new DesignDrawingEntity();
        drawing.setId(id);
        drawing.setPackageId(packageId);
        drawing.setProductCategory(category);
        drawing.setVersion("A/" + versionSeq);
        drawing.setVersionSeq(versionSeq);
        return drawing;
    }

    // ==================== getInstructionPreviewUrl（在线模式） ====================

    @Nested
    @DisplayName("getInstructionPreviewUrl（在线模式）")
    class GetInstructionPreviewUrl {

        @Test
        @DisplayName("生成指令单上下文使用提单业务员姓名，业务员为空时联系人留空")
        void buildInstructionContext_usesOrderOperatorName() throws Exception {
            order.setDoctorName("李医生");
            order.setOperatorName("王业务员");

            var method = DesignDocServiceImpl.class.getDeclaredMethod(
                    "buildInstructionContext", OrderMainEntity.class, DesignPackageEntity.class,
                    List.class, String.class, LocalDateTime.class);
            method.setAccessible(true);

            InstructionExcelBuilder.BuildContext context =
                    (InstructionExcelBuilder.BuildContext) method.invoke(
                            docService, order, pkg, List.of(), "A/1", LocalDateTime.now());

            assertEquals("王业务员", context.getContactName());

            order.setOperatorName(null);
            context = (InstructionExcelBuilder.BuildContext) method.invoke(
                    docService, order, pkg, List.of(), "A/1", LocalDateTime.now());

            assertNull(context.getContactName());
        }

        @Test
        @DisplayName("场景1：首次调用，自动生成 A/1，isConfirmed=0")
        void firstTime_generatesA1() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(2L);
                when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(null);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(LocalDateTime.now().minusHours(1));
                when(codeGeneratorService.generate(any())).thenReturn("ZL-0001");
                when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(new DesignProductEntity()));
                when(productFileService.listByProductIds(any())).thenReturn(List.of(buildProductFile()));
                when(instructionBuilder.build(any())).thenReturn(new byte[]{1, 2, 3});
                when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
                when(instructionService.save(any())).thenReturn(true);

                DocItemVO result = docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID);

                assertNotNull(result);
                assertEquals("A/1", result.getVersion());
                assertEquals("file-001", result.getFileId());
                assertEquals(Boolean.TRUE, result.getTemplateWorkbook());
                assertEquals(0, result.getIsConfirmed());
                verify(instructionService).save(argThat(e -> Integer.valueOf(0).equals(e.getIsConfirmed())));
            }
        }

        @Test
        @DisplayName("场景4：打印信息未变化，复用已有版本，不触发重新生成")
        void dataUnchanged_reusesExisting() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                // 已有记录，generateTime 在数据变化时间之后（数据未变）
                LocalDateTime generateTime = LocalDateTime.now().minusMinutes(10);
                LocalDateTime dataTime = generateTime.minusMinutes(5); // 数据更新在生成之前

                DesignInstructionEntity latest = new DesignInstructionEntity();
                latest.setId(1L);
                latest.setVersionSeq(1);
                latest.setVersion("A/1");
                latest.setGenerateTime(generateTime);
                latest.setTemplateFileId("file-001");
                latest.setTemplateFileUrl("http://storage/test.xlsx");
                latest.setIsConfirmed(1);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(2L);
                when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(latest);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(dataTime);
                pkg.setUpdateTime(dataTime);

                DocItemVO result = docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID);

                assertNotNull(result);
                assertEquals("A/1", result.getVersion());
                assertEquals(1, result.getIsConfirmed());
                // 未触发重新生成
                verify(instructionService, never()).save(any());
                verify(instructionService, never()).updateById(any());
                verify(instructionBuilder, never()).build(any());
            }
        }

        @Test
        @DisplayName("场景2：数据变化且未封版，覆盖当前版本，isConfirmed 重置为 0")
        void dataChanged_notSealed_overwritesAndResetsConfirmed() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                LocalDateTime generateTime = LocalDateTime.now().minusHours(2);
                LocalDateTime dataTime = LocalDateTime.now().minusHours(1); // 数据更新在生成之后

                DesignInstructionEntity latest = new DesignInstructionEntity();
                latest.setId(1L);
                latest.setVersionSeq(1);
                latest.setVersion("A/1");
                latest.setInstructionCode("ZL-0001");
                latest.setGenerateTime(generateTime);
                latest.setRevisedFileId(null); // 未封版
                latest.setIsConfirmed(1); // 已确认，但数据变了，应重置

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(2L);
                when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(latest);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(dataTime);
                pkg.setUpdateTime(generateTime.minusMinutes(30)); // 包更新时间早于产品更新时间
                when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(new DesignProductEntity()));
                when(productFileService.listByProductIds(any())).thenReturn(List.of(buildProductFile()));
                when(instructionBuilder.build(any())).thenReturn(new byte[]{1, 2, 3});
                when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
                when(instructionService.updateById(any())).thenReturn(true);

                DocItemVO result = docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID);

                assertNotNull(result);
                assertEquals("A/1", result.getVersion()); // 版本号不变
                // 覆盖时 isConfirmed 重置为 0
                verify(instructionService).updateById(argThat(e -> Integer.valueOf(0).equals(e.getIsConfirmed())));
                verify(instructionService, never()).save(any()); // 覆盖，不新建
            }
        }

        @Test
        @DisplayName("场景3：数据变化且已封版，新建下一版本（A/2），isConfirmed=0")
        void dataChanged_sealed_createsNewVersion() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                LocalDateTime generateTime = LocalDateTime.now().minusHours(2);
                LocalDateTime dataTime = LocalDateTime.now().minusHours(1);

                DesignInstructionEntity latest = new DesignInstructionEntity();
                latest.setId(1L);
                latest.setVersionSeq(1);
                latest.setVersion("A/1");
                latest.setGenerateTime(generateTime);
                latest.setRevisedFileId("revised-001"); // 已封版
                latest.setSourceType(com.yigongbao.common.constant.StatusConstants.SOURCE_TYPE_MANUAL);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(2L);
                when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(latest);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(dataTime);
                pkg.setUpdateTime(generateTime.minusMinutes(30));
                when(codeGeneratorService.generate(any())).thenReturn("ZL-0002");
                when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(new DesignProductEntity()));
                when(productFileService.listByProductIds(any())).thenReturn(List.of(buildProductFile()));
                when(instructionBuilder.build(any())).thenReturn(new byte[]{1, 2, 3});
                when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
                when(instructionService.save(any())).thenReturn(true);

                DocItemVO result = docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID);

                assertNotNull(result);
                assertEquals("A/2", result.getVersion()); // 新版本
                verify(instructionService).save(argThat(e ->
                        Integer.valueOf(0).equals(e.getIsConfirmed()) && e.getVersionSeq() == 2));
            }
        }

        @Test
        @DisplayName("打印信息未填写时抛出 PRINT_INFO_REQUIRED")
        void noPrintInfo_throwsException() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(0L);

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID));
                assertEquals(ErrorCodeEnum.PRINT_INFO_REQUIRED.getCode(), ex.getCode());
            }
        }

        @Test
        @DisplayName("非订单设计师时抛出 DESIGN_OPERATOR_NOT_ALLOWED")
        void notDesigner_throwsException() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(999L); // 非设计师

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);

                assertThrows(BusinessException.class,
                        () -> docService.getInstructionPreviewUrl(ORDER_ID, PACKAGE_ID));
            }
        }
    }

    // ==================== getDrawingPreviewUrl（在线模式） ====================

    @Nested
    @DisplayName("getDrawingPreviewUrl（在线模式）")
    class GetDrawingPreviewUrl {

        @Test
        @DisplayName("场景1：首次调用，自动生成 A/1，isConfirmed=0")
        void firstTime_generatesA1() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(2L);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(null);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(LocalDateTime.now().minusHours(1));
                when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(new DesignProductEntity()));
                when(productFileService.listByProductIds(any())).thenReturn(List.of(buildProductFile()));
                when(screenshotService.listFileIdsByPackageFileIds(any())).thenReturn(Collections.emptyMap());
                when(drawingBuilder.build(any())).thenCallRealMethod();
                when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
                when(drawingService.save(any())).thenReturn(true);

                DocItemVO result = docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID);

                assertNotNull(result);
                assertEquals("A/1", result.getVersion());
                assertEquals("file-001", result.getFileId());
                assertEquals(0, result.getIsConfirmed());
                verify(drawingService).save(argThat(e -> Integer.valueOf(0).equals(e.getIsConfirmed())
                        && "qr-file-001".equals(e.getQrFileId())));
                verify(drawingBuilder).build(argThat(ctx ->
                        "FRONTEND_FILE".equals(ctx.getQrSource())
                                && ctx.getQrBytes() != null
                                && ctx.getQrBytes().length > 0));
                var context = org.mockito.ArgumentCaptor.forClass(DrawingExcelBuilder.BuildContext.class);
                verify(drawingBuilder).build(context.capture());
                assertEquals("PUBLIC-01", context.getValue().getOrderCode());
                assertEquals("PUBLIC-01-001", context.getValue().getPackageCode());
                assertDrawingViewerTarget();
                verify(fileService).downloadToBytes("qr-file-001");
            }
        }

        @Test
        void unreadableUploadedQrCannotTriggerRepeatedRegenerationOrReplaceConfirmedState() throws Exception {
            when(orderMainService.getById(ORDER_ID)).thenReturn(order);
            when(productService.count(any())).thenReturn(1L);
            var existing = new DesignDrawingEntity();
            existing.setVersionSeq(1);
            existing.setVersion("A/1");
            existing.setGenerateTime(LocalDateTime.now());
            existing.setTemplateFileId("cached");
            existing.setIsConfirmed(0);
            when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(existing);
            when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
            when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(existing.getGenerateTime().minusDays(1));
            when(fileService.downloadToBytes("qr-file-001")).thenReturn(new byte[]{1, 2, 3});
            assertEquals("cached", docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID).getFileId());
            assertEquals("cached", docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID).getFileId());
            verify(drawingBuilder, never()).build(any());
            verify(drawingService, never()).updateById(any());
        }

        @org.junit.jupiter.params.ParameterizedTest
        @org.junit.jupiter.params.provider.ValueSource(strings = {"", "relative/#/aiView", "order:42"})
        void refusesToGenerateDrawingWhenNoValidViewerTargetIsAvailable(String configuration) throws Exception {
            when(orderMainService.getById(ORDER_ID)).thenReturn(order);
            when(productService.count(any())).thenReturn(1L);
            when(configService.getConfigValue(SystemConfigKeyEnum.IMAGING_VIEWER_BASE_URL.getKey())).thenReturn(configuration);
            when(fileService.downloadToBytes("qr-file-001")).thenReturn(new byte[]{1, 2, 3});
            assertTrue(assertThrows(BusinessException.class, () -> docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID)).getMessage().contains("阅片器"));
            verify(drawingBuilder, never()).build(any());
            verify(fileService, never()).uploadBytes(any(), any(), any());
        }

        @Test
        @DisplayName("首次生成但没有前端二维码时使用后端兜底二维码")
        void firstTimeWithoutQr_usesBackendFallback() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(1L);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(null);
                when(fileService.listByBiz("10.21", ORDER_ID)).thenReturn(Collections.emptyList());
                when(productService.list(any(LambdaQueryWrapper.class)))
                        .thenReturn(List.of(new DesignProductEntity()));
                when(productFileService.listByProductIds(any())).thenReturn(Collections.emptyList());
                when(screenshotService.listFileIdsByPackageFileIds(any())).thenReturn(Collections.emptyMap());
                when(drawingBuilder.build(any())).thenCallRealMethod();
                when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
                when(drawingService.save(any())).thenReturn(true);

                DocItemVO result = docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID);

                assertEquals("file-001", result.getFileId());
                verify(drawingBuilder).build(argThat(ctx ->
                        "BACKEND_FALLBACK".equals(ctx.getQrSource())
                                && ctx.getQrBytes() != null
                                && ctx.getQrBytes().length > 0));
                assertDrawingViewerTarget();
                verify(drawingService).save(argThat(e -> e.getQrFileId() == null));
                verify(fileService, never()).downloadToBytes(anyString());
            }
        }

        private void assertDrawingViewerTarget() throws Exception {
            var bytes = ArgumentCaptor.forClass(byte[].class);
            verify(fileService).uploadBytes(bytes.capture(), anyString(), anyString());
            try (var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook(
                    new java.io.ByteArrayInputStream(bytes.getValue()))) {
                var qr = workbook.getSheetAt(0).getDrawingPatriarch().getShapes().stream()
                        .filter(org.apache.poi.xssf.usermodel.XSSFPicture.class::isInstance)
                        .map(org.apache.poi.xssf.usermodel.XSSFPicture.class::cast)
                        .filter(pic -> pic.getClientAnchor().getCol1() == 12 && pic.getClientAnchor().getRow1() == 0)
                        .findFirst().orElseThrow();
                var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(qr.getPictureData().getData()));
                var bitmap = new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(
                        new com.google.zxing.client.j2se.BufferedImageLuminanceSource(image)));
                String link = new com.google.zxing.qrcode.QRCodeReader().decode(bitmap).getText();
                assertTrue(link.startsWith("http://viewer/#/aiView?kv="));
                assertTrue(link.endsWith("&orderId=" + ORDER_ID));
                String kv = link.substring(link.indexOf("?kv=") + 4, link.indexOf("&orderId="));
                var payload = new com.fasterxml.jackson.databind.ObjectMapper().readTree(java.util.Base64.getDecoder().decode(kv));
                for (String route : List.of("dcm", "stl", "mark")) {
                    var request = payload.path("paths").path(route + "Path");
                    assertEquals("/api/imaging/v1/" + route, request.path("path").asText());
                    assertEquals("post", request.path("type").asText());
                    if (!"mark".equals(route)) assertEquals(ORDER_ID.longValue(), request.path("params").path("orderId").asLong());
                    else assertTrue(request.path("params").isObject() && request.path("params").isEmpty());
                }
                assertEquals("", payload.at("/token/Authorization").textValue());
            }
        }

        @Test
        @DisplayName("场景4：打印信息未变化，复用已有版本，不触发重新生成")
        void dataUnchanged_reusesExisting() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                LocalDateTime generateTime = LocalDateTime.now().minusMinutes(10);
                LocalDateTime dataTime = generateTime.minusMinutes(5);

                DesignDrawingEntity latest = new DesignDrawingEntity();
                latest.setId(1L);
                latest.setVersionSeq(1);
                latest.setVersion("A/1");
                latest.setGenerateTime(generateTime);
                latest.setTemplateFileId("file-001");
                latest.setTemplateFileUrl("http://storage/test.xlsx");
                latest.setQrFileId("qr-file-001");
                latest.setIsConfirmed(1);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(2L);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(latest);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(dataTime);
                pkg.setUpdateTime(dataTime);

                DocItemVO result = docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID);

                assertNotNull(result);
                assertEquals("A/1", result.getVersion());
                assertEquals(1, result.getIsConfirmed());
                verify(drawingService, never()).save(any());
                verify(drawingService, never()).updateById(any());
                verify(drawingBuilder, never()).build(any());
            }
        }

        @Test
        @DisplayName("当前二维码替换后，自动图纸重新生成并记录新二维码快照")
        void qrChanged_regeneratesAutoDrawing() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                LocalDateTime generateTime = LocalDateTime.now().minusMinutes(10);
                LocalDateTime dataTime = generateTime.minusMinutes(5);
                DesignDrawingEntity latest = new DesignDrawingEntity();
                latest.setId(1L);
                latest.setVersionSeq(1);
                latest.setVersion("A/1");
                latest.setGenerateTime(generateTime);
                latest.setTemplateFileId("old-file");
                latest.setQrFileId("old-qr-file");

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(1L);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(latest);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(dataTime);
                pkg.setUpdateTime(dataTime);
                when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(new DesignProductEntity()));
                when(productFileService.listByProductIds(any())).thenReturn(Collections.emptyList());
                when(screenshotService.listFileIdsByPackageFileIds(any())).thenReturn(Collections.emptyMap());
                when(drawingBuilder.build(any())).thenReturn(new byte[]{4, 5, 6});
                when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
                when(drawingService.updateById(any())).thenReturn(true);

                docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID);

                verify(drawingService).updateById(argThat(e -> "qr-file-001".equals(e.getQrFileId())));
                verify(fileService).downloadToBytes("qr-file-001");
            }
        }

        @Test
        @DisplayName("当前二维码替换后，已确认的自动图纸保持原版本")
        void qrChanged_keepsConfirmedAutoDrawing() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                LocalDateTime generateTime = LocalDateTime.now().minusMinutes(10);
                LocalDateTime dataTime = generateTime.minusMinutes(5);
                DesignDrawingEntity latest = new DesignDrawingEntity();
                latest.setId(1L);
                latest.setVersionSeq(1);
                latest.setVersion("A/1");
                latest.setGenerateTime(generateTime);
                latest.setTemplateFileId("confirmed-file");
                latest.setQrFileId("old-qr-file");
                latest.setIsConfirmed(StatusConstants.CONFIRMED);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(1L);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(latest);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(dataTime);
                pkg.setUpdateTime(dataTime);

                DocItemVO result = docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID);

                assertNotNull(result);
                assertEquals("confirmed-file", result.getFileId());
                assertEquals(StatusConstants.CONFIRMED, result.getIsConfirmed());
                verify(drawingService, never()).updateById(any());
                verify(drawingService, never()).save(any());
                verify(drawingBuilder, never()).build(any());
            }
        }

        @Test
        @DisplayName("当前二维码替换后，手工图纸保持原版本不自动重生成")
        void qrChanged_keepsManualDrawing() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                LocalDateTime generateTime = LocalDateTime.now().minusMinutes(10);
                LocalDateTime dataTime = generateTime.minusMinutes(5);
                DesignDrawingEntity latest = new DesignDrawingEntity();
                latest.setId(1L);
                latest.setVersionSeq(1);
                latest.setVersion("A/1");
                latest.setSourceType(com.yigongbao.common.constant.StatusConstants.SOURCE_TYPE_MANUAL);
                latest.setGenerateTime(generateTime);
                latest.setTemplateFileId("manual-file");
                FileVO metadata = new FileVO();
                metadata.setFileExt("PDF");
                when(fileService.listByIds(List.of("manual-file"))).thenReturn(List.of(metadata));
                latest.setQrFileId("old-qr-file");

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(1L);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(latest);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(dataTime);
                pkg.setUpdateTime(dataTime);

                DocItemVO result = docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID);

                assertEquals("manual-file", result.getFileId());
                assertEquals(Boolean.FALSE, result.getTemplateWorkbook());
                verify(drawingBuilder, never()).build(any());
                verify(drawingService, never()).updateById(any());
                verify(drawingService, never()).save(any());
            }
        }
    }

    @Nested
    @DisplayName("downloadDrawing（线下模式）")
    class DownloadDrawing {

        @Test
        @DisplayName("文件流传输不包含在图纸准备事务中")
        void streamingIsOutsideDrawingPreparationTransaction() throws NoSuchMethodException {
            assertNull(DesignDocServiceImpl.class.getMethod(
                    "downloadDrawing", Long.class, Long.class, String.class, HttpServletResponse.class)
                    .getAnnotation(Transactional.class));
        }

        @Test
        void firstTime_generatesWithCurrentQrAndDownloadsDrawing() throws Exception {
            when(orderMainService.getById(ORDER_ID)).thenReturn(order);
            when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
            when(productService.count(any())).thenReturn(1L);
            when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(null);
            when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(new DesignProductEntity()));
            when(productFileService.listByProductIds(any())).thenReturn(Collections.emptyList());
            when(screenshotService.listFileIdsByPackageFileIds(any())).thenReturn(Collections.emptyMap());
            when(drawingBuilder.build(any())).thenReturn(new byte[]{4, 5, 6});
            when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
            when(drawingService.save(any())).thenReturn(true);

            docService.downloadDrawing(ORDER_ID, PACKAGE_ID, mock(HttpServletResponse.class));

            verify(fileService).download(eq("file-001"), eq("零五-未分类图纸.xlsx"),
                    any(HttpServletResponse.class));
            verify(drawingService).save(argThat(e -> "qr-file-001".equals(e.getQrFileId())));
        }

        @Test
        @DisplayName("复用历史分类图纸时使用产品类型中文名称下载")
        void existingDrawing_downloadsWithChineseCategoryName() throws Exception {
            AtomicBoolean transactionActive = new AtomicBoolean(false);
            when(transactionTemplate.execute(any(TransactionCallback.class))).thenAnswer(invocation -> {
                TransactionCallback<?> callback = invocation.getArgument(0);
                transactionActive.set(true);
                try {
                    return callback.doInTransaction(mock(TransactionStatus.class));
                } finally {
                    transactionActive.set(false);
                }
            });
            when(orderMainService.getById(ORDER_ID)).thenReturn(order);
            DesignProductEntity product = new DesignProductEntity();
            product.setProductCategory("17.2");
            when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(product));
            when(productService.count(any())).thenReturn(1L);

            DesignDrawingEntity latest = new DesignDrawingEntity();
            latest.setId(1L);
            latest.setPackageId(PACKAGE_ID);
            latest.setProductCategory("17.2");
            latest.setVersion("A/1");
            latest.setVersionSeq(1);
            latest.setSourceType(com.yigongbao.common.constant.StatusConstants.SOURCE_TYPE_AUTO);
            latest.setTemplateFileId("legacy-file");
            latest.setGenerateTime(LocalDateTime.now());
            latest.setQrFileId("qr-file-001");
            when(drawingService.getLatestVersion(PACKAGE_ID, "17.2")).thenReturn(latest);
            when(designProductMapper.getLatestUpdateTime(PACKAGE_ID))
                    .thenReturn(latest.getGenerateTime().minusMinutes(1));
            when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
            when(designQueryHelper.getDictName("17.2")).thenAnswer(invocation -> {
                assertFalse(transactionActive.get(), "下载展示名应在图纸准备事务提交后解析");
                return "导板类";
            });

            HttpServletResponse response = mock(HttpServletResponse.class);
            docService.downloadDrawing(ORDER_ID, PACKAGE_ID, "17.2", response);

            verify(fileService).download("legacy-file", "零五-导板类图纸.xlsx", response);
            verify(fileService, never()).uploadBytes(any(), any(), any());
        }

        @Test
        @DisplayName("产品类型字典缺失时历史图纸使用未分类下载名")
        void existingDrawing_withoutCategoryName_downloadsWithFallbackName() throws Exception {
            when(orderMainService.getById(ORDER_ID)).thenReturn(order);
            DesignProductEntity product = new DesignProductEntity();
            product.setProductCategory("17.2");
            when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(product));
            when(productService.count(any())).thenReturn(1L);

            DesignDrawingEntity latest = new DesignDrawingEntity();
            latest.setId(1L);
            latest.setPackageId(PACKAGE_ID);
            latest.setProductCategory("17.2");
            latest.setVersion("A/1");
            latest.setVersionSeq(1);
            latest.setSourceType(com.yigongbao.common.constant.StatusConstants.SOURCE_TYPE_AUTO);
            latest.setTemplateFileId("legacy-file");
            latest.setGenerateTime(LocalDateTime.now());
            latest.setQrFileId("qr-file-001");
            when(drawingService.getLatestVersion(PACKAGE_ID, "17.2")).thenReturn(latest);
            when(designProductMapper.getLatestUpdateTime(PACKAGE_ID))
                    .thenReturn(latest.getGenerateTime().minusMinutes(1));
            when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);

            HttpServletResponse response = mock(HttpServletResponse.class);
            docService.downloadDrawing(ORDER_ID, PACKAGE_ID, "17.2", response);

            verify(fileService).download("legacy-file", "零五-未分类图纸.xlsx", response);
            verify(fileService, never()).uploadBytes(any(), any(), any());
        }

        @Test
        @DisplayName("首次生成分类图纸时使用产品类型中文名称上传")
        void newDrawing_uploadsWithChineseCategoryName() throws Exception {
            when(orderMainService.getById(ORDER_ID)).thenReturn(order);
            when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
            DesignProductEntity product = new DesignProductEntity();
            product.setId(1L);
            product.setProductCategory("17.2");
            when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(product));
            when(productService.count(any())).thenReturn(1L);
            when(drawingService.getLatestVersion(PACKAGE_ID, "17.2")).thenReturn(null);
            when(productFileService.listByProductIds(any())).thenReturn(Collections.emptyList());
            when(screenshotService.listFileIdsByPackageFileIds(any())).thenReturn(Collections.emptyMap());
            when(drawingBuilder.build(any())).thenReturn(new byte[]{4, 5, 6});
            when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
            when(drawingService.save(any())).thenReturn(true);
            when(designQueryHelper.getDictName("17.2")).thenReturn("导板类");

            docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID, "17.2");

            verify(fileService).uploadBytes(any(), eq("零五-导板类图纸.xlsx"),
                    eq(com.yigongbao.common.enums.FileBizTypeEnum.DRAWING_FILE.getDictCode()));
        }

        @Test
        @DisplayName("产品类型字典缺失时首次生成图纸使用未分类上传名")
        void newDrawing_withoutCategoryName_uploadsWithFallbackName() throws Exception {
            when(orderMainService.getById(ORDER_ID)).thenReturn(order);
            when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
            DesignProductEntity product = new DesignProductEntity();
            product.setId(1L);
            product.setProductCategory("17.2");
            when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(product));
            when(productService.count(any())).thenReturn(1L);
            when(drawingService.getLatestVersion(PACKAGE_ID, "17.2")).thenReturn(null);
            when(productFileService.listByProductIds(any())).thenReturn(Collections.emptyList());
            when(screenshotService.listFileIdsByPackageFileIds(any())).thenReturn(Collections.emptyMap());
            when(drawingBuilder.build(any())).thenReturn(new byte[]{4, 5, 6});
            when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
            when(drawingService.save(any())).thenReturn(true);

            docService.getDrawingPreviewUrl(ORDER_ID, PACKAGE_ID, "17.2");

            verify(fileService).uploadBytes(any(), eq("零五-未分类图纸.xlsx"),
                    eq(com.yigongbao.common.enums.FileBizTypeEnum.DRAWING_FILE.getDictCode()));
        }
    }

    // ==================== downloadInstruction（线下模式） ====================

    @Nested
    @DisplayName("downloadInstruction（线下模式）")
    class DownloadInstruction {

        @Test
        @DisplayName("打印信息未变化时，复用已有文件流式下载，不重新生成")
        void dataUnchanged_downloadsExistingFile() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                LocalDateTime generateTime = LocalDateTime.now().minusMinutes(10);
                LocalDateTime dataTime = generateTime.minusMinutes(5);

                DesignInstructionEntity latest = new DesignInstructionEntity();
                latest.setId(1L);
                latest.setVersionSeq(1);
                latest.setVersion("A/1");
                latest.setGenerateTime(generateTime);
                latest.setTemplateFileId("file-001");
                latest.setIsConfirmed(0);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(2L);
                when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(latest);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(dataTime);
                pkg.setUpdateTime(dataTime);
                doNothing().when(fileService).download(eq("file-001"), any());

                HttpServletResponse response = mock(HttpServletResponse.class);
                assertDoesNotThrow(() -> docService.downloadInstruction(ORDER_ID, PACKAGE_ID, response));

                verify(fileService).download(eq("file-001"), any());
                verify(instructionBuilder, never()).build(any()); // 未重新生成
            }
        }

        @Test
        @DisplayName("首次下载时自动生成并流式返回")
        void firstTime_generatesAndDownloads() throws Exception {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.count(any())).thenReturn(2L);
                when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(null);
                when(designProductMapper.getLatestUpdateTime(PACKAGE_ID)).thenReturn(LocalDateTime.now().minusHours(1));
                when(codeGeneratorService.generate(any())).thenReturn("ZL-0001");
                when(productService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(new DesignProductEntity()));
                when(productFileService.listByProductIds(any())).thenReturn(List.of(buildProductFile()));
                when(instructionBuilder.build(any())).thenReturn(new byte[]{1, 2, 3});
                when(fileService.uploadBytes(any(), any(), any())).thenReturn(mockFileVO);
                when(instructionService.save(any())).thenReturn(true);
                doNothing().when(fileService).download(eq("file-001"), any());

                HttpServletResponse response = mock(HttpServletResponse.class);
                assertDoesNotThrow(() -> docService.downloadInstruction(ORDER_ID, PACKAGE_ID, response));

                verify(instructionBuilder).build(any());
                verify(fileService).download(eq("file-001"), any());
            }
        }
    }

    // ==================== uploadRevisedInstruction ====================

    @Nested
    @DisplayName("uploadRevisedInstruction")
    class UploadRevisedInstruction {

        @Test
        @DisplayName("追加批次进行中时拒绝不带批次ID的旧指令单接口")
        void legacyEndpointRejectedWhenAppendBatchUnfinished() {
            order.setStatus(2020);
            DesignPackageBatchEntity batch = new DesignPackageBatchEntity();
            batch.setId(99L);
            when(packageBatchService.findUnfinished(ORDER_ID)).thenReturn(batch);
            when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);

            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                assertThrows(BusinessException.class,
                        () -> docService.uploadRevisedInstruction(ORDER_ID, PACKAGE_ID, 1L,
                                mock(MultipartFile.class)));
            }
            verifyNoInteractions(instructionService, fileService);
        }

        @Test
        @DisplayName("上传修订版指令单后自动确认（isConfirmed=1）")
        void uploadRevised_autoConfirms() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);

                DesignInstructionEntity entity = new DesignInstructionEntity();
                entity.setId(1L);
                entity.setPackageId(PACKAGE_ID);
                entity.setIsConfirmed(0);
                entity.setVersionSeq(1);
                when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(entity);
                when(fileService.uploadFile(any(), any())).thenReturn(mockFileVO);
                when(instructionService.save(any())).thenReturn(true);

                docService.uploadRevisedInstruction(ORDER_ID, PACKAGE_ID, 1L, mock(MultipartFile.class));

                verify(instructionService).save(argThat(e ->
                        Integer.valueOf(1).equals(e.getIsConfirmed())
                                && "A/2".equals(e.getVersion())
                                && e.getTemplateFileId() != null));
            }
        }

        @Test
        @DisplayName("版本不存在时抛出 DOC_VERSION_NOT_FOUND")
        void notFound_throwsException() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(instructionService.getLatestVersion(PACKAGE_ID)).thenReturn(null);

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.uploadRevisedInstruction(ORDER_ID, PACKAGE_ID, 999L,
                                mock(MultipartFile.class)));
                assertEquals(ErrorCodeEnum.DOC_VERSION_NOT_FOUND.getCode(), ex.getCode());
            }
        }

    }

    // ==================== uploadRevisedDrawing ====================

    @Nested
    @DisplayName("uploadRevisedDrawing")
    class UploadRevisedDrawing {

        @Test
        @DisplayName("上传修订版图纸后自动确认（isConfirmed=1）")
        void uploadRevised_autoConfirms() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);

                DesignDrawingEntity entity = new DesignDrawingEntity();
                entity.setId(1L);
                entity.setPackageId(PACKAGE_ID);
                entity.setIsConfirmed(0);
                entity.setVersionSeq(1);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(entity);
                when(fileService.uploadFile(any(), any())).thenReturn(mockFileVO);
                when(drawingService.save(any())).thenReturn(true);

                docService.uploadRevisedDrawing(ORDER_ID, PACKAGE_ID, 1L, mock(MultipartFile.class));

                verify(drawingService).save(argThat(e ->
                        Integer.valueOf(1).equals(e.getIsConfirmed())
                                && "A/2".equals(e.getVersion())
                                && e.getTemplateFileId() != null));
            }
        }

        @Test
        @DisplayName("版本不存在时抛出 DOC_VERSION_NOT_FOUND")
        void notFound_throwsException() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(null);

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.uploadRevisedDrawing(ORDER_ID, PACKAGE_ID, 999L,
                                mock(MultipartFile.class)));
                assertEquals(ErrorCodeEnum.DOC_VERSION_NOT_FOUND.getCode(), ex.getCode());
            }
        }

        @Test
        @DisplayName("路径 ID 不是分类最新版时拒绝上传且无文件副作用")
        void staleId_throwsBeforeUploadingFile() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);
                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.list(any(LambdaQueryWrapper.class)))
                        .thenReturn(List.of(product(PACKAGE_ID, "17.1")));
                DesignDrawingEntity latest = drawing(PACKAGE_ID, "17.1", 2L, 2);
                when(drawingService.getLatestVersion(PACKAGE_ID, "17.1")).thenReturn(latest);
                when(fileService.uploadFile(any(), any())).thenReturn(mockFileVO);

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.uploadRevisedDrawing(ORDER_ID, PACKAGE_ID, "17.1", 1L,
                                mock(MultipartFile.class)));

                assertEquals(ErrorCodeEnum.DOC_VERSION_NOT_FOUND.getCode(), ex.getCode());
                verify(fileService, never()).uploadFile(any(), any());
                verify(drawingService, never()).save(any());
            }
        }

        @Test
        @DisplayName("事务首次数据库读取即锁定数据包行")
        void locksPackageRowBeforeOtherDatabaseReads() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);
                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                DesignDrawingEntity latest = drawing(PACKAGE_ID, null, 1L, 1);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(latest);
                when(fileService.uploadFile(any(), any())).thenReturn(mockFileVO);
                when(drawingService.save(any())).thenReturn(true);

                docService.uploadRevisedDrawing(ORDER_ID, PACKAGE_ID, 1L, mock(MultipartFile.class));

                InOrder inOrder = inOrder(packageService, orderMainService, designQueryHelper, drawingService);
                inOrder.verify(packageService).getOne(any(LambdaQueryWrapper.class), eq(false));
                inOrder.verify(orderMainService).checkNotClassicCase(ORDER_ID, "上传图纸");
                inOrder.verify(designQueryHelper).checkDesignPhase(ORDER_ID);
                inOrder.verify(drawingService).getLatestVersion(PACKAGE_ID);
                ArgumentCaptor<LambdaQueryWrapper<DesignPackageEntity>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
                verify(packageService).getOne(queryCaptor.capture(), eq(false));
                assertTrue(queryCaptor.getValue().getSqlSegment().toUpperCase().contains("FOR UPDATE"));
            }
        }

        @Test
        @DisplayName("解析分类时忽略空白分类")
        void blankCategory_isIgnoredWhenResolvingCurrentCategory() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);
                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.list(any(LambdaQueryWrapper.class)))
                        .thenReturn(List.of(product(PACKAGE_ID, " "), product(PACKAGE_ID, "17.1")));
                DesignDrawingEntity latest = drawing(PACKAGE_ID, "17.1", 1L, 1);
                when(drawingService.getLatestVersion(PACKAGE_ID, "17.1")).thenReturn(latest);
                when(fileService.uploadFile(any(), any())).thenReturn(mockFileVO);
                when(drawingService.save(any())).thenReturn(true);

                assertDoesNotThrow(() -> docService.uploadRevisedDrawing(
                        ORDER_ID, PACKAGE_ID, 1L, mock(MultipartFile.class)));

                verify(drawingService).getLatestVersion(PACKAGE_ID, "17.1");
            }
        }

        @Test
        @DisplayName("已移除分类拒绝修订且无文件副作用")
        void removedCategory_isRejectedBeforeUploadingFile() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);
                when(productService.list(any(LambdaQueryWrapper.class)))
                        .thenReturn(List.of(product(PACKAGE_ID, "17.2")));
                DesignDrawingEntity removedCategoryDrawing = drawing(PACKAGE_ID, "17.1", 1L, 1);
                when(drawingService.getLatestVersion(PACKAGE_ID, "17.1")).thenReturn(removedCategoryDrawing);

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.uploadRevisedDrawing(ORDER_ID, PACKAGE_ID, "17.1", 1L,
                                mock(MultipartFile.class)));

                assertEquals(ErrorCodeEnum.DOC_VERSION_NOT_FOUND.getCode(), ex.getCode());
                verify(fileService, never()).uploadFile(any(), any());
                verify(drawingService, never()).save(any());
            }
        }
    }

    // ==================== confirmDrawing ====================

    @Nested
    @DisplayName("confirmDrawing")
    class ConfirmDrawing {

        @Test
        @DisplayName("确认图纸成功（isConfirmed=1，confirmTime 已填充）")
        void confirm_success() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);

                DesignDrawingEntity entity = new DesignDrawingEntity();
                entity.setId(1L);
                entity.setPackageId(PACKAGE_ID);
                entity.setIsConfirmed(0);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(entity);
                when(drawingService.getById(1L)).thenReturn(entity);
                when(drawingService.updateById(any())).thenReturn(true);

                assertDoesNotThrow(() -> docService.confirmDrawing(ORDER_ID, PACKAGE_ID, 1L));

                verify(drawingService).updateById(argThat(e ->
                        Integer.valueOf(1).equals(e.getIsConfirmed()) && e.getConfirmTime() != null));
            }
        }

        @Test
        @DisplayName("图纸版本不存在时抛出 DOC_VERSION_NOT_FOUND")
        void notFound_throwsException() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(null);

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.confirmDrawing(ORDER_ID, PACKAGE_ID, 999L));
                assertEquals(ErrorCodeEnum.DOC_VERSION_NOT_FOUND.getCode(), ex.getCode());
            }
        }

        @Test
        @DisplayName("图纸版本不属于当前数据包时抛出 DOC_VERSION_NOT_FOUND")
        void wrongPackage_throwsException() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);

                DesignDrawingEntity entity = new DesignDrawingEntity();
                entity.setId(1L);
                entity.setPackageId(999L); // 不属于当前 packageId
                when(drawingService.getLatestVersion(PACKAGE_ID)).thenReturn(entity);
                when(drawingService.getById(1L)).thenReturn(entity);

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.confirmDrawing(ORDER_ID, PACKAGE_ID, 1L));
                assertEquals(ErrorCodeEnum.DOC_VERSION_NOT_FOUND.getCode(), ex.getCode());
            }
        }

        @Test
        @DisplayName("历史版本不能代替分类最新版确认")
        void historicalVersion_throwsException() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);
                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.list(any(LambdaQueryWrapper.class)))
                        .thenReturn(List.of(product(PACKAGE_ID, "17.1")));
                DesignDrawingEntity latest = drawing(PACKAGE_ID, "17.1", 2L, 2);
                when(drawingService.getLatestVersion(PACKAGE_ID, "17.1")).thenReturn(latest);
                when(drawingService.getById(1L)).thenReturn(drawing(PACKAGE_ID, "17.1", 1L, 1));

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.confirmDrawing(ORDER_ID, PACKAGE_ID, "17.1", 1L));

                assertEquals(ErrorCodeEnum.DOC_VERSION_NOT_FOUND.getCode(), ex.getCode());
                verify(drawingService, never()).updateById(any());
            }
        }

        @Test
        @DisplayName("分类最新版确认成功")
        void categoryLatestVersion_confirmsSuccessfully() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);
                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(productService.list(any(LambdaQueryWrapper.class)))
                        .thenReturn(List.of(product(PACKAGE_ID, "17.1")));
                DesignDrawingEntity latest = drawing(PACKAGE_ID, "17.1", 2L, 2);
                latest.setIsConfirmed(0);
                when(drawingService.getLatestVersion(PACKAGE_ID, "17.1")).thenReturn(latest);
                when(drawingService.getById(2L)).thenReturn(latest);
                when(drawingService.updateById(any())).thenReturn(true);

                docService.confirmDrawing(ORDER_ID, PACKAGE_ID, "17.1", 2L);

                verify(drawingService).updateById(argThat(entity -> entity.getId().equals(2L)
                        && Integer.valueOf(1).equals(entity.getIsConfirmed())));
            }
        }
    }

    // ==================== confirmInstruction ====================

    @Nested
    @DisplayName("confirmInstruction")
    class ConfirmInstruction {

        @Test
        @DisplayName("确认指令单成功（isConfirmed=1，confirmTime 已填充）")
        void confirm_success() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);

                DesignInstructionEntity entity = new DesignInstructionEntity();
                entity.setId(1L);
                entity.setPackageId(PACKAGE_ID);
                entity.setIsConfirmed(0);
                when(instructionService.getById(1L)).thenReturn(entity);
                when(instructionService.updateById(any())).thenReturn(true);

                assertDoesNotThrow(() -> docService.confirmInstruction(ORDER_ID, PACKAGE_ID, 1L));

                verify(instructionService).updateById(argThat(e ->
                        Integer.valueOf(1).equals(e.getIsConfirmed()) && e.getConfirmTime() != null));
            }
        }

        @Test
        @DisplayName("指令单版本不存在时抛出 DOC_VERSION_NOT_FOUND")
        void notFound_throwsException() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);
                when(instructionService.getById(999L)).thenReturn(null);

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.confirmInstruction(ORDER_ID, PACKAGE_ID, 999L));
                assertEquals(ErrorCodeEnum.DOC_VERSION_NOT_FOUND.getCode(), ex.getCode());
            }
        }

        @Test
        @DisplayName("指令单版本不属于当前数据包时抛出 DOC_VERSION_NOT_FOUND")
        void wrongPackage_throwsException() {
            try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class)) {
                stpMock.when(StpUtil::getLoginIdAsLong).thenReturn(USER_ID);

                when(orderMainService.getById(ORDER_ID)).thenReturn(order);
                when(packageService.getById(PACKAGE_ID)).thenReturn(pkg);

                DesignInstructionEntity entity = new DesignInstructionEntity();
                entity.setId(1L);
                entity.setPackageId(999L);
                when(instructionService.getById(1L)).thenReturn(entity);

                BusinessException ex = assertThrows(BusinessException.class,
                        () -> docService.confirmInstruction(ORDER_ID, PACKAGE_ID, 1L));
                assertEquals(ErrorCodeEnum.DOC_VERSION_NOT_FOUND.getCode(), ex.getCode());
            }
        }

    }

    // ==================== 辅助方法 ====================

    private DesignProductFileEntity buildProductFile() {
        DesignProductFileEntity f = new DesignProductFileEntity();
        f.setId(1L);
        f.setDesignProductId(1L);
        f.setPackageFileId(100L);
        f.setPackageFileName("左髋骨.stl");
        return f;
    }
}
