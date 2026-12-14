package com.yigongbao.module.production.record.service.impl;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.RoleCodeEnum;
import com.yigongbao.common.enums.SystemConfigKeyEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.common.service.PrinterRecordUsageChecker;
import com.yigongbao.flow.enums.FlowActionEnum;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.flow.facade.FlowFacade;
import com.yigongbao.flow.operator.FlowOperator;
import com.yigongbao.flow.result.TransitionResult;
import com.yigongbao.flow.service.FlowStatusColorResolver;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.device.entity.DeviceEntity;
import com.yigongbao.module.basic.device.enums.DeviceTypeEnum;
import com.yigongbao.module.basic.device.mapper.DeviceMapper;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignPackageFileEntity;
import com.yigongbao.module.design.mapper.DesignPackageFileMapper;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.constants.ProductionConstants;
import com.yigongbao.module.production.helper.FlowCardExcelBuilder;
import com.yigongbao.module.production.process.entity.ProductionProcessEntity;
import com.yigongbao.module.production.process.mapper.ProductionProcessMapper;
import com.yigongbao.module.production.product.entity.ProductionProductEntity;
import com.yigongbao.module.production.product.mapper.ProductionProductMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductModelMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductModelMapper.ModelFile;
import com.yigongbao.module.production.record.dto.ProductionRecordPageDTO;
import com.yigongbao.module.production.record.dto.SaveProductionColumnConfigDTO;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import com.yigongbao.module.production.record.service.PrinterAvailabilityService;
import com.yigongbao.module.production.record.dto.AssignDeviceDTO;
import com.yigongbao.module.production.record.dto.AssignProductWeightDTO;
import com.yigongbao.module.production.device.service.IDeviceUsageCounterService;
import com.yigongbao.module.production.product.service.IProductNumberService;
import com.yigongbao.module.production.record.vo.ProductionColumnConfigVO;
import com.yigongbao.module.production.record.vo.ProductionRecordVO;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.mapper.UserMapper;
import com.yigongbao.module.system.user.service.UserHospitalService;
import com.yigongbao.module.system.user.service.UserService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProductionRecordServiceImplTest {

    @Mock private ProductionRecordMapper recordMapper;
    @Mock private CodeGeneratorService codeGeneratorService;
    @Mock private DesignPackageMapper designPackageMapper;
    @Mock private com.yigongbao.module.design.mapper.ProcessingApplicationMapper applicationMapper;
    @Mock private com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper applicationDocumentMapper;
    @Mock private DesignPackageFileMapper designPackageFileMapper;
    @Mock private OrderMainMapper orderMainMapper;
    @Mock private com.yigongbao.module.order.mapper.OrderModificationApplyMapper modificationApplies;
    @Mock private com.yigongbao.module.order.helper.OrderQueryHelper orderQueryHelper;
    @Mock private DeviceMapper deviceMapper;
    @Mock private ProductionProductMapper productMapper;
    @Mock private ProductionProductModelMapper productModelMapper;
    @Mock private ProductionProcessMapper processMapper;
    @Mock private FlowFacade flowFacade;
    @Mock private FlowStatusColorResolver flowStatusColorResolver;
    @Mock private UserMapper userMapper;
    @Mock private UserHospitalService userHospitalService;
    @Mock private ConfigService configService;
    @Mock private UserService userService;
    @Mock private ObjectMapper objectMapper;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private FlowCardExcelBuilder flowCardExcelBuilder;
    @Mock private com.yigongbao.module.basic.file.service.FileService fileService;
    @Mock private PrinterRecordUsageChecker usageChecker;
    @Mock private PrinterAvailabilityService availabilityService;
    @Mock private IDeviceUsageCounterService deviceUsageCounterService;
    @Mock private IProductNumberService productNumberService;

    @InjectMocks
    private ProductionRecordServiceImpl recordService;

    @BeforeEach
    void setUp() throws Exception {
        Field f = ServiceImpl.class.getDeclaredField("baseMapper");
        f.setAccessible(true);
        f.set(recordService, recordMapper);
        lenient().when(recordMapper.findOrderIdForCard(1L)).thenReturn(10L);
        lenient().when(designPackageMapper.selectById(1L)).thenReturn(pkg(1L, 10L));
        lenient().when(fileService.generateDownloadUrl("https://file/package.zip", "YG000001-001.zip"))
                .thenReturn("https://file/signed-package");
        lenient().when(orderMainMapper.selectById(10L)).thenReturn(order(10L, 1));
        lenient().when(orderMainMapper.selectByIdForUpdate(10L)).thenReturn(order(10L, ProductionConstants.ORDER_TYPE_MEDICAL));
        lenient().when(recordMapper.selectLatestDispatchedAppendId(anyLong())).thenReturn(null);
        PrinterAvailabilityService realAvailabilityService = new PrinterAvailabilityService();
        lenient().when(availabilityService.toPrinterVOs(any())).thenAnswer(invocation ->
                realAvailabilityService.toPrinterVOs(invocation.getArgument(0)));
        lenient().when(availabilityService.toPrinterVOsIgnoringConnection(any())).thenAnswer(invocation ->
                realAvailabilityService.toPrinterVOsIgnoringConnection(invocation.getArgument(0)));

        if (TableInfoHelper.getTableInfo(ProductionRecordEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(
                    new org.apache.ibatis.session.Configuration(), "");
            TableInfoHelper.initTableInfo(assistant, ProductionRecordEntity.class);
        }
        if (TableInfoHelper.getTableInfo(OrderMainEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(
                    new org.apache.ibatis.session.Configuration(), "");
            TableInfoHelper.initTableInfo(assistant, OrderMainEntity.class);
        }
        if (TableInfoHelper.getTableInfo(ProductionProcessEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(
                    new org.apache.ibatis.session.Configuration(), "");
            TableInfoHelper.initTableInfo(assistant, ProductionProcessEntity.class);
        }
        if (TableInfoHelper.getTableInfo(DeviceEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(
                    new org.apache.ibatis.session.Configuration(), "");
            TableInfoHelper.initTableInfo(assistant, DeviceEntity.class);
        }
        lenient().when(userMapper.selectById(1L))
                .thenReturn(productionWorker(1L, 88L, "生产中心A"));
    }

    // ---- getRecordDetail ----

    @Mock private com.yigongbao.module.design.mapper.DesignInstructionMapper designInstructionMapper;
    @Mock private com.yigongbao.module.design.mapper.DesignDrawingMapper designDrawingMapper;

    @ParameterizedTest
    @CsvSource({"pdf,application/pdf", "xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "docx,application/vnd.openxmlformats-officedocument.wordprocessingml.document"})
    void cardDocumentsKeepRegisteredFormatAndDisplayName(String extension, String mime) {
        var card = record(1L, 10L, 3030);
        card.setProcessingCenterId(88L);
        card.setDesignPackageId(1L);
        when(recordMapper.selectDetailById(1L)).thenReturn(card);
        var manual = new com.yigongbao.module.design.entity.DesignInstructionEntity();
        manual.setTemplateFileId("current");
        manual.setTemplateFileUrl("https://file/object");
        manual.setSourceType("MANUAL");
        when(designInstructionMapper.selectOne(any())).thenReturn(manual);
        var drawing = new com.yigongbao.module.design.entity.DesignDrawingEntity();
        drawing.setTemplateFileId("previous");
        drawing.setRevisedFileId("current");
        drawing.setRevisedFileUrl("https://file/object");
        when(designDrawingMapper.selectOne(any())).thenReturn(drawing);
        var metadata = new com.yigongbao.module.basic.file.vo.FileVO();
        metadata.setFileName("修订-ORD-001." + extension);
        metadata.setFileExt(extension);
        metadata.setFileType(mime);
        metadata.setFileUrl("https://file/object");
        when(fileService.getMetadataByUrl("https://file/object")).thenReturn(metadata);
        String expectedName = "修订-YG000001." + extension;
        when(fileService.generateDownloadUrl("https://file/object", expectedName)).thenReturn("https://file/download");
        try (var stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            var detail = recordService.getRecordDetail(1L);
            for (var file : List.of(detail.getInstructionFile(), detail.getDrawingFile())) {
                assertEquals(expectedName, file.getFileName());
                assertEquals(mime, file.getFileType());
                assertEquals(extension, file.getFileExt());
                assertEquals("https://file/object", file.getFileUrl());
                assertEquals("https://file/download", file.getDownloadUrl());
            }
        }
    }

    @Test
    void getRecordDetail_recordNotFound_throwsException() {
        when(recordMapper.selectDetailById(99L)).thenReturn(null);
        assertEquals(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> recordService.getRecordDetail(99L)).getCode());
    }

    @ParameterizedTest
    @CsvSource({"1,0,0", "1,1,1", "2,1,0", "2,0,0", ",1,0"})
    void getRecordDetail_found_returnsVoWithProducts(Integer cardType, int orderUdi, int expectedUdi) {
        ProductionRecordEntity record = new ProductionRecordEntity();
        record.setId(1L);
        record.setRecordNo("REC-001");
        record.setFlowCardFileUrl("/flow-card.xlsx");
        record.setFlowCardGenerateTime(java.time.LocalDateTime.now());
        record.setContentUpdateTime(record.getFlowCardGenerateTime());
        ProductionProductEntity product = new ProductionProductEntity();
        product.setId(10L);
        product.setWeight(new BigDecimal("12.35"));
        product.setUdiCode("PRODUCT-UDI");
        record.setOrderId(10L);
        record.setOrderType(cardType);
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        order.setProvideUdi(orderUdi);
        order.setPublicOrderCode("PUBLIC-007");
        record.setOrderCode("REAL");
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        when(recordMapper.selectDetailById(1L)).thenReturn(record);
        when(productMapper.selectList(any())).thenReturn(List.of(product));

        record.setProcessingCenterId(88L);
        ProductionRecordVO vo;
        try (var stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            vo = recordService.getRecordDetail(1L);
        }

        assertNotNull(vo);
        assertEquals("REC-001", vo.getRecordNo());
        assertEquals(expectedUdi, vo.getProvideUdi());
        assertEquals("PUBLIC-007", vo.getOrderCode());
        assertEquals("PRODUCT-UDI", vo.getProducts().get(0).getUdiCode());
        assertEquals(1, vo.getProducts().size());
        assertEquals(new BigDecimal("12.35"), vo.getProducts().get(0).getWeight());
    }

    @Test
    void recordDetailGroupsOrderedModelsByProductAndFallsBackToLegacyFile() {
        var card = new ProductionRecordEntity();
        card.setId(1L);
        card.setOrderId(10L);
        card.setProcessingCenterId(88L);
        var guide = new ProductionProductEntity();
        guide.setId(71L);
        guide.setFileName("定位导板.stl");
        var legacy = new ProductionProductEntity();
        legacy.setId(72L);
        legacy.setFileName("截骨导板.stl");
        when(recordMapper.selectDetailById(1L)).thenReturn(card);
        when(productMapper.selectList(any())).thenReturn(List.of(guide, legacy));
        when(productModelMapper.listFilesForRecord(1L)).thenReturn(List.of(
                new ModelFile(71L, "定位导板.stl"), new ModelFile(71L, "槽10.stl")));

        try (var stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            var products = recordService.getRecordDetail(1L).getProducts();
            assertEquals(2, products.size());
            assertEquals(List.of("定位导板.stl", "槽10.stl"),
                    products.get(0).getModelFileNames());
            assertEquals(List.of("截骨导板.stl"),
                    products.get(1).getModelFileNames());
        }
    }

    @Test
    void newCardDetailsShowOnlyTheArchivedApplicationWithinProductionScope() {
        stubArchivedCard();
        when(userMapper.selectById(1L)).thenReturn(productionWorker(1L, 8L, "B"), productionWorker(1L, 9L, "A"));
        when(userHospitalService.getDataScopeType(1L)).thenReturn(com.yigongbao.common.enums.DataScopeTypeEnum.CENTER);
        try (var stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            assertThrows(BusinessException.class, () -> recordService.getRecordDetail(1L));
            var detail = recordService.getRecordDetail(1L);
            assertEquals("preview", detail.getProcessingApplicationFile().getFileUrl());
            assertEquals("application address", detail.getProcessingPostalAddress());
            assertEquals(LocalDateTime.of(2027, 1, 1, 12, 0), detail.getProcessingDeliveryTime());
            assertNull(detail.getInstructionFile());
        }
    }

    private ProductionRecordEntity stubArchivedCard() {
        var card = record(1L, 10L, 3030);
        card.setProcessingApplicationId(40L);
        card.setDesignPackageId(50L);
        card.setProcessingCenterId(9L);
        when(recordMapper.selectDetailById(1L)).thenReturn(card);
        when(recordMapper.selectDetailByRecordNo("REC-1")).thenReturn(card);
        when(designPackageMapper.selectById(50L)).thenReturn(pkg(50L, 10L));
        var order = order(10L, 2);
        order.setCenterId(9L);
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        var app = new com.yigongbao.module.design.entity.ProcessingApplicationEntity();
        app.setId(40L);
        app.setPackageId(50L);
        app.setOrderId(10L);
        app.setStatus("ARCHIVED");
        app.setRevision(3);
        app.setArchivedDocumentId(60L);
        app.setPostalAddress("application address");
        app.setDeliveryTime(LocalDateTime.of(2027, 1, 1, 12, 0));
        var doc = new com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity();
        doc.setApplicationId(40L);
        doc.setRevision(3);
        doc.setFileId("frozen");
        when(applicationMapper.selectById(40L)).thenReturn(app);
        when(applicationDocumentMapper.selectById(60L)).thenReturn(doc);
        when(fileService.getById("frozen")).thenReturn(uploadedFile("preview"));
        return card;
    }

    @Test
    void designerCardAccessDoesNotExposeAnArchiveOutsideEachBusinessPermissionScope() {
        var card = stubArchivedCard();
        var designer = productionWorker(1L, 8L, "B");
        designer.setRoleCode(RoleCodeEnum.DESIGNER.getCode());
        when(userMapper.selectById(1L)).thenReturn(designer);
        when(userHospitalService.getDataScopeType(1L)).thenReturn(com.yigongbao.common.enums.DataScopeTypeEnum.CENTER);
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            var session = mock(SaSession.class);
            stp.when(StpUtil::getSession).thenReturn(session);
            when(session.get("permissions")).thenReturn(List.of("design:View"));
            assertNoApplicationDetails(recordService.getRecordDetail(1L));
            assertNoApplicationDetails(recordService.getByRecordNo("REC-1"));
            when(session.get("permissions")).thenReturn(List.of("design:View", "manufacture:View"));
            assertNoApplicationDetails(recordService.getRecordDetail(1L));
            designer.setCenterId(9L);
            assertEquals("preview", recordService.getByRecordNo("REC-1").getProcessingApplicationFile().getFileUrl());
            when(session.get("permissions")).thenReturn(List.of("Quality"));
            assertEquals("preview", recordService.getByRecordNo("REC-1").getProcessingApplicationFile().getFileUrl());
            when(session.get("permissions")).thenReturn(List.of("storage:View"));
            assertEquals("application address", recordService.getRecordDetail(1L).getProcessingPostalAddress());
            designer.setCenterId(8L);
            when(session.get("permissions")).thenReturn(List.of("design:View", "order:View"));
            when(userHospitalService.getDataScopeType(1L)).thenReturn(com.yigongbao.common.enums.DataScopeTypeEnum.SELF);
            when(orderMainMapper.selectList(any())).thenReturn(List.of(), List.of(order(10L, 2)));
            assertNoApplicationDetails(recordService.getByRecordNo("REC-1"));
            assertEquals("application address", recordService.getRecordDetail(1L).getProcessingPostalAddress());

            when(session.get("permissions")).thenReturn(List.of("design:View", "design:ProcessingApplicationView"));
            assertEquals("preview", recordService.getRecordDetail(1L).getProcessingApplicationFile().getFileUrl());
            var page = new Page<ProductionRecordEntity>(1, 10);
            page.setRecords(List.of(card));
            when(recordMapper.selectPage(any(Page.class), any())).thenReturn(page);
            assertNoApplicationDetails(recordService.pageRecords(new ProductionRecordPageDTO()).getRecords().get(0));
        }
    }

    private void assertNoApplicationDetails(ProductionRecordVO card) {
        assertEquals(1L, card.getId());
        assertNull(card.getProcessingApplicationFile());
        assertNull(card.getProcessingPostalAddress());
        assertNull(card.getProcessingDeliveryTime());
    }

    @Test
    void getRecordDetail_returnsLatestStoredFlowCardWithoutGenerating() {
        ProductionRecordEntity record = new ProductionRecordEntity();
        record.setId(2L);
        record.setOrderId(20L);
        record.setFlowCardFileUrl("/latest-flow-card.xlsx");
        when(orderMainMapper.selectById(20L)).thenReturn(order(20L, 1));
        when(recordMapper.selectDetailById(2L)).thenReturn(record);
        when(productMapper.selectList(any())).thenReturn(Collections.emptyList());

        record.setProcessingCenterId(88L);
        ProductionRecordVO vo;
        try (var stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            vo = recordService.getRecordDetail(2L);
        }

        assertNotNull(vo.getFlowCardFile());
        assertEquals("/latest-flow-card.xlsx", vo.getFlowCardFile().getFileUrl());
        verifyNoInteractions(flowCardExcelBuilder);
        verify(fileService).generateDownloadUrl("/latest-flow-card.xlsx", "流转卡.xlsx");
    }

    // ---- pageRecords ----

    @Test
    void pageRecords_mapsProductionEndTimeToPrintFinishTimeForListCompatibility() {
        LocalDateTime printFinishTime = LocalDateTime.of(2026, 8, 10, 10, 30);
        LocalDateTime postProcessingEndTime = LocalDateTime.of(2026, 8, 10, 11, 45);
        ProductionRecordEntity record = record(1L, 10L, FlowStatusEnum.PRINT_COMPLETED.getValue());
        record.setPrintFinishTime(printFinishTime);
        record.setPostProcessingEndTime(postProcessingEndTime);
        record.setOrderType(ProductionConstants.ORDER_TYPE_MEDICAL);
        var processingCard = record(2L, 10L, FlowStatusEnum.PRINT_COMPLETED.getValue());
        processingCard.setOrderType(ProductionConstants.ORDER_TYPE_NON_MEDICAL);

        Page<ProductionRecordEntity> entityPage = new Page<>(1, 10);
        entityPage.setRecords(List.of(record, processingCard));
        entityPage.setTotal(2);
        when(recordMapper.selectPage(any(Page.class), any())).thenReturn(entityPage);
        when(productMapper.selectList(any())).thenReturn(Collections.emptyList());
        OrderMainEntity listOrder = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        listOrder.setProvideUdi(1);
        when(orderMainMapper.selectList(any())).thenReturn(List.of(listOrder));

        ProductionRecordPageDTO dto = new ProductionRecordPageDTO();
        dto.setProcessingCenterId(20L);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);

            IPage<ProductionRecordVO> result = recordService.pageRecords(dto);

            assertEquals(1, result.getRecords().get(0).getProvideUdi());
            assertEquals(0, result.getRecords().get(1).getProvideUdi());
            assertEquals(printFinishTime, result.getRecords().get(0).getPrintFinishTime());
            assertEquals(printFinishTime, result.getRecords().get(0).getPostProcessingEndTime());
        }
    }

    @Test
    void pageRecords_allowsDesignerToQueryAllRecords() {
        UserEntity designer = new UserEntity();
        designer.setRoleCode(RoleCodeEnum.DESIGNER.getCode());
        designer.setCenterId(null);
        when(userMapper.selectById(1L)).thenReturn(designer);
        when(userHospitalService.getDataScopeType(1L)).thenReturn(
                com.yigongbao.common.enums.DataScopeTypeEnum.ORG);
        Page<ProductionRecordEntity> entityPage = new Page<>(1, 10);
        entityPage.setRecords(Collections.emptyList());
        when(recordMapper.selectPage(any(Page.class), any())).thenReturn(entityPage);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);

            recordService.pageRecords(new ProductionRecordPageDTO());
        }

        verify(recordMapper).selectPage(any(Page.class), any(LambdaQueryWrapper.class));
        verify(orderMainMapper, never()).selectList(any());
    }

    @Test
    void pageRecords_orderCreateTimeEndUsesNextDayExclusiveBoundary() {
        ProductionRecordPageDTO dto = new ProductionRecordPageDTO();
        dto.setProcessingCenterId(20L);
        dto.setOrderCreateTimeEnd(LocalDateTime.of(2026, 8, 25, 0, 0));

        Page<ProductionRecordEntity> entityPage = new Page<>(1, 10);
        entityPage.setRecords(Collections.emptyList());
        entityPage.setTotal(0);
        when(recordMapper.selectPage(any(Page.class), any())).thenReturn(entityPage);
        when(orderMainMapper.selectList(any())).thenReturn(Collections.emptyList());

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.pageRecords(dto);
        }

        ArgumentCaptor<LambdaQueryWrapper> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(orderMainMapper).selectList(captor.capture());
        assertThat(captor.getValue().getExpression().getNormal()).isNotEmpty();
        LocalDateTime exclusiveEnd = ReflectionTestUtils.invokeMethod(recordService, "toExclusiveEndTime",
                LocalDateTime.of(2026, 8, 25, 0, 0));
        assertThat(exclusiveEnd)
                .isEqualTo(LocalDateTime.of(2026, 8, 26, 0, 0));
    }

    @Test
    void generateFlowCardExcel_recordNotFound_throwsException() {
        when(recordMapper.selectById(99L)).thenReturn(null);
        when(productMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(processMapper.selectList(any())).thenReturn(Collections.emptyList());

        assertEquals(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> recordService.generateFlowCardExcel(99L)).getCode());
    }

    @Test
    void generateFlowCardExcelMapsProductFileNameIntoBuildContext() throws Exception {
        ProductionRecordEntity record = record(1L, 10L, FlowStatusEnum.PRINT_COMPLETED.getValue());
        record.setRecordNo("REC-001");
        LocalDateTime printStartTime = LocalDateTime.of(2026, 8, 25, 10, 20, 30);
        LocalDateTime printFinishTime = LocalDateTime.of(2026, 8, 25, 11, 5, 30);
        record.setPrintStartTime(printStartTime);
        record.setPrintFinishTime(printFinishTime);
        ProductionProductEntity product = new ProductionProductEntity();
        product.setFileName("folder/product.stl");
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        com.yigongbao.module.basic.file.vo.FileVO uploadedFile = new com.yigongbao.module.basic.file.vo.FileVO();
        uploadedFile.setFileUrl("https://files/card.xlsx");
        when(recordMapper.selectById(1L)).thenReturn(record);
        when(productMapper.selectList(any())).thenReturn(List.of(product));
        when(processMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        when(flowCardExcelBuilder.build(any())).thenReturn(new byte[] {1});
        when(fileService.uploadBytes(any(), anyString(), anyString())).thenReturn(uploadedFile);

        recordService.generateFlowCardExcel(1L);

        ArgumentCaptor<FlowCardExcelBuilder.BuildContext> contextCaptor =
                ArgumentCaptor.forClass(FlowCardExcelBuilder.BuildContext.class);
        verify(flowCardExcelBuilder).build(contextCaptor.capture());
        assertEquals("folder/product.stl", contextCaptor.getValue().getProducts().get(0).getFileName());
        assertEquals(printStartTime, contextCaptor.getValue().getPrintStartTime());
        assertEquals(printFinishTime, contextCaptor.getValue().getPrintFinishTime());
    }

    @Test
    void regeneratesFlowCardWithOrderedModelsAndOneQuantityPerFinishedProduct() throws Exception {
        var card = flowCardRecord(41L, 88L);
        card.setFlowCardFileUrl("/old-flow-card.xlsx");
        card.setTotalProductCount(2);
        var multi = new ProductionProductEntity();
        multi.setId(71L);
        multi.setProductNo("NO-1");
        multi.setFileName("folder/髋骨.stl");
        var legacy = new ProductionProductEntity();
        legacy.setId(72L);
        legacy.setProductNo("NO-2");
        legacy.setFileName("old/导板.stl");
        when(recordMapper.selectById(41L)).thenReturn(card);
        when(productMapper.selectList(any())).thenReturn(List.of(multi, legacy));
        when(productModelMapper.listFilesForRecord(41L)).thenReturn(List.of(
                new ModelFile(71L, "folder/ORD-001-髋骨.stl"), new ModelFile(71L, "nested/股骨.v2.stl")));
        when(flowCardExcelBuilder.build(any())).thenCallRealMethod();
        var newFile = new com.yigongbao.module.basic.file.vo.FileVO();
        newFile.setFileUrl("/new-flow-card.xlsx");
        when(fileService.uploadBytes(any(), anyString(), anyString())).thenReturn(newFile);

        assertEquals(newFile.getFileUrl(), recordService.generateFlowCardExcel(41L).getFileUrl());
        var uploaded = ArgumentCaptor.forClass(byte[].class);
        verify(fileService).uploadBytes(uploaded.capture(), anyString(), anyString());
        try (var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook(
                new java.io.ByteArrayInputStream(uploaded.getValue()))) {
            var sheet = workbook.getSheetAt(0);
            assertEquals("YG000001-001", sheet.getRow(2).getCell(2).getStringCellValue());
            assertEquals("2", sheet.getRow(2).getCell(5).getStringCellValue());
            assertEquals("YG000001-髋骨", sheet.getRow(16).getCell(5).getStringCellValue());
            assertEquals("股骨.v2", sheet.getRow(17).getCell(5).getStringCellValue());
            assertEquals("导板", sheet.getRow(18).getCell(5).getStringCellValue());
            assertEquals("NO-1", sheet.getRow(16).getCell(0).getStringCellValue());
            assertEquals("1", sheet.getRow(16).getCell(4).getStringCellValue());
            assertEquals("NO-2", sheet.getRow(18).getCell(0).getStringCellValue());
            assertEquals("1", sheet.getRow(18).getCell(4).getStringCellValue());
            assertTrue(sheet.getMergedRegions().stream().anyMatch(r -> r.formatAsString().equals("E17:E18")));
            sheet.validateMergedRegions();
        }
    }

    @Test
    void generateFlowCardExcel_prefersAssignedProcessDeviceNo_withoutFallbackQuery() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        ProductionProcessEntity process = process("print", "ASSIGNED-PRINTER", null);

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, List.of(process));

        assertEquals("ASSIGNED-PRINTER", context.getProcesses().get(0).getDeviceNo());
        verify(deviceMapper, never()).selectOne(any());
        verify(processMapper, never()).update(any(), any());
    }

    @Test
    void generateFlowCardExcel_missingPrimaryDevice_queriesSameCenterAndMappedTypeWithLimitOne() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        ProductionProcessEntity process = process("wash", null, null);
        DeviceEntity device = device(2L, DeviceTypeEnum.WASH_CONTAINER.getCode(), 88L, "WASH-88");
        when(deviceMapper.selectOne(any())).thenReturn(device);

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, List.of(process));

        assertEquals("WASH-88", context.getProcesses().get(0).getDeviceNo());
        ArgumentCaptor<LambdaQueryWrapper<DeviceEntity>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(deviceMapper).selectOne(queryCaptor.capture());
        LambdaQueryWrapper<DeviceEntity> query = queryCaptor.getValue();
        assertThat(query.getSqlSegment()).contains("LIMIT 1");
        assertThat(query.getSqlSelect().replace("_", "")).containsIgnoringCase("deviceId");
        assertThat(query.getSqlSegment().replace("_", "")).containsIgnoringCase("centerId").containsIgnoringCase("deviceType");
    }

    @Test
    void generateFlowCardExcel_deviceFallback_usesSingleLimitedQuery() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        ProductionProcessEntity process = process("wash", null, null);
        when(deviceMapper.selectOne(any()))
                .thenReturn(device(2L, DeviceTypeEnum.WASH_CONTAINER.getCode(), 88L, "WASH-88-FIRST"));

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, List.of(process));

        assertEquals(1, context.getProcesses().size());
        assertEquals("WASH-88-FIRST", context.getProcesses().get(0).getDeviceNo());
        ArgumentCaptor<LambdaQueryWrapper<DeviceEntity>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(deviceMapper, times(1)).selectOne(queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment()).contains("LIMIT 1");
    }

    @Test
    void generateFlowCardExcel_cleanDryMissingSecondaryDevice_usesAirCompressor() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        ProductionProcessEntity process = process("clean_dry", "CLEANER-88", null);
        DeviceEntity compressor = device(3L, DeviceTypeEnum.AIR_COMPRESSOR.getCode(), 88L, "AIR-88");
        when(deviceMapper.selectOne(any())).thenReturn(compressor);

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, List.of(process));

        assertEquals("CLEANER-88", context.getProcesses().get(0).getDeviceNo());
        assertEquals("AIR-88", context.getProcesses().get(0).getSecondaryDeviceNo());
        ArgumentCaptor<LambdaQueryWrapper<DeviceEntity>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(deviceMapper).selectOne(queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment().replace("_", ""))
                .containsIgnoringCase("centerId").containsIgnoringCase("deviceType")
                .doesNotContain(DeviceTypeEnum.DRYER.getCode());
    }

    @Test
    void generateFlowCardExcel_missingDevices_mapsNonPrintProcessTypes_andCachesOneQueryPerType() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        List<ProductionProcessEntity> processes = List.of(
                process("print", null, null),
                process("wash", null, null),
                process("cure", null, null),
                process("clean_dry", null, null),
                process("pack", null, null),
                process("wash", null, null));
        List<LambdaQueryWrapper<DeviceEntity>> queries = Collections.synchronizedList(new ArrayList<>());
        when(deviceMapper.selectOne(any())).thenAnswer(invocation -> {
            LambdaQueryWrapper<DeviceEntity> query = invocation.getArgument(0);
            queries.add(query);
            return device((long) queries.size(), "fallback", 88L, "FALLBACK");
        });

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, processes);

        assertEquals(java.util.Arrays.asList(null, "FALLBACK", "FALLBACK", "FALLBACK", "FALLBACK", "FALLBACK"),
                context.getProcesses().stream().map(FlowCardExcelBuilder.ProcessInfo::getDeviceNo).toList());
        assertEquals("FALLBACK", context.getProcesses().get(3).getSecondaryDeviceNo());
        assertEquals(5, queries.size());
        queries.forEach(query -> {
            assertThat(query.getSqlSegment()).contains("LIMIT 1");
            assertThat(query.getSqlSelect().replace("_", "")).containsIgnoringCase("deviceId");
            assertThat(query.getSqlSegment().replace("_", "")).containsIgnoringCase("centerId").containsIgnoringCase("deviceType");
        });
        assertNull(ReflectionTestUtils.invokeMethod(
                recordService, "getFlowCardDeviceType", "print"));
        assertEquals(DeviceTypeEnum.WASH_CONTAINER.getCode(), ReflectionTestUtils.invokeMethod(
                recordService, "getFlowCardDeviceType", "wash"));
        assertEquals(DeviceTypeEnum.UV_CURING.getCode(), ReflectionTestUtils.invokeMethod(
                recordService, "getFlowCardDeviceType", "cure"));
        assertEquals(DeviceTypeEnum.ULTRASONIC_CLEANER.getCode(), ReflectionTestUtils.invokeMethod(
                recordService, "getFlowCardDeviceType", "clean_dry"));
        assertEquals(DeviceTypeEnum.SEALING_MACHINE.getCode(), ReflectionTestUtils.invokeMethod(
                recordService, "getFlowCardDeviceType", "pack"));
    }

    @Test
    void generateFlowCardExcel_missingPrintDevice_doesNotQueryPrinterFallback() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        ProductionProcessEntity process = process("print", null, null);

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, List.of(process));

        assertNull(context.getProcesses().get(0).getDeviceNo());
        verify(deviceMapper, never()).selectOne(any());
        verify(processMapper, never()).update(any(), any());
    }

    @Test
    void generateFlowCardExcel_fillsMissingProcessTimesFromPrintFinishTime() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        LocalDateTime printFinish = LocalDateTime.of(2026, 8, 25, 14, 25);
        record.setPrintStartTime(LocalDateTime.of(2026, 8, 25, 11, 45));
        record.setPrintFinishTime(printFinish);
        List<ProductionProcessEntity> processes = List.of(
                process("print", "PRINTER-1", null),
                process("wash", null, null),
                process("cure", null, null),
                process("clean_dry", null, null));
        when(deviceMapper.selectOne(any())).thenReturn(device(2L, DeviceTypeEnum.WASH_CONTAINER.getCode(), 88L, "WASH-88"));

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, processes);

        assertEquals(LocalDateTime.of(2026, 8, 25, 14, 27), context.getProcesses().get(1).getStartTime());
        assertEquals(LocalDateTime.of(2026, 8, 25, 14, 37), context.getProcesses().get(1).getEndTime());
        assertEquals(LocalDateTime.of(2026, 8, 25, 14, 38), context.getProcesses().get(2).getStartTime());
        assertEquals(LocalDateTime.of(2026, 8, 25, 15, 18), context.getProcesses().get(2).getEndTime());
        assertEquals(LocalDateTime.of(2026, 8, 25, 15, 19), context.getProcesses().get(3).getStartTime());
        assertEquals(LocalDateTime.of(2026, 8, 25, 15, 29), context.getProcesses().get(3).getEndTime());
    }

    @Test
    void generateFlowCardExcel_ignoresExistingWashTimesAndUsesEstimatedSchedule() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        record.setPrintFinishTime(LocalDateTime.of(2026, 8, 25, 14, 25));
        ProductionProcessEntity wash = process("wash", "WASH-88", null);
        wash.setStartTime(LocalDateTime.of(2026, 8, 25, 16, 0));

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, List.of(wash));

        assertEquals(LocalDateTime.of(2026, 8, 25, 14, 27), context.getProcesses().get(0).getStartTime());
        assertEquals(LocalDateTime.of(2026, 8, 25, 14, 37), context.getProcesses().get(0).getEndTime());
    }

    @Test
    void generateFlowCardExcel_ignoresExistingCureTimesAndUsesEstimatedSchedule() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        record.setPrintFinishTime(LocalDateTime.of(2026, 8, 25, 14, 25));
        ProductionProcessEntity cure = process("cure", "CURE-88", null);
        cure.setEndTime(LocalDateTime.of(2026, 8, 25, 17, 0));

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, List.of(cure));

        assertEquals(LocalDateTime.of(2026, 8, 25, 14, 38), context.getProcesses().get(0).getStartTime());
        assertEquals(LocalDateTime.of(2026, 8, 25, 15, 18), context.getProcesses().get(0).getEndTime());
    }

    @Test
    void generateFlowCardExcel_medicalRecordCompletesMissingProcessesForExcelOnly() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        record.setOrderType(ProductionConstants.ORDER_TYPE_MEDICAL);
        record.setPrintDeviceCode("REAL-PRINTER");
        record.setPrintFinishTime(LocalDateTime.of(2026, 8, 25, 14, 25));
        ProductionProcessEntity print = process("print", null, null);
        when(deviceMapper.selectOne(any())).thenAnswer(invocation -> {
            LambdaQueryWrapper<DeviceEntity> query = invocation.getArgument(0);
            String deviceType = (String) queryParamByColumn(query, "deviceType");
            return switch (deviceType) {
                case "WASH_CONTAINER" -> device(2L, deviceType, 88L, "WASH-88");
                case "UV_CURING" -> device(3L, deviceType, 88L, "CURE-88");
                case "ULTRASONIC_CLEANER" -> device(4L, deviceType, 88L, "CLEAN-88");
                case "AIR_COMPRESSOR" -> device(5L, deviceType, 88L, "AIR-88");
                case "SEALING_MACHINE" -> device(6L, deviceType, 88L, "PACK-88");
                default -> fail("不应查询打印设备或未知设备类型: " + deviceType);
            };
        });

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, List.of(print));

        assertEquals(List.of("print", "wash", "cure", "clean_dry", "pack"),
                context.getProcesses().stream().map(FlowCardExcelBuilder.ProcessInfo::getProcessType).toList());
        assertEquals(List.of("REAL-PRINTER", "WASH-88", "CURE-88", "CLEAN-88", "PACK-88"),
                context.getProcesses().stream().map(FlowCardExcelBuilder.ProcessInfo::getDeviceNo).toList());
        assertEquals("AIR-88", context.getProcesses().get(3).getSecondaryDeviceNo());
        verify(processMapper, never()).insert((ProductionProcessEntity) any());
        verify(processMapper, never()).update(any(), any());
    }

    @Test
    void generateFlowCardExcel_missingRecordOrderType_usesOrderTypeToCompleteProcesses() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        record.setOrderType(null);
        ProductionProcessEntity print = process("print", "REAL-PRINTER", null);

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(
                record, List.of(print), ProductionConstants.ORDER_TYPE_MEDICAL);

        assertEquals(List.of("print", "wash", "cure", "clean_dry", "pack"),
                context.getProcesses().stream().map(FlowCardExcelBuilder.ProcessInfo::getProcessType).toList());
    }

    @Test
    void generateFlowCardExcel_deviceFallback_missingDevice_doesNotWriteDeviceBack() throws Exception {
        ProductionRecordEntity record = flowCardRecord(1L, 88L);
        ProductionProcessEntity process = process("clean_dry", null, null);
        when(deviceMapper.selectOne(any())).thenReturn(null);

        FlowCardExcelBuilder.BuildContext context = generateFlowCardContext(record, List.of(process));

        assertNull(context.getProcesses().get(0).getDeviceNo());
        assertNull(context.getProcesses().get(0).getSecondaryDeviceNo());
        verify(processMapper, never()).update(any(), any());
        verify(processMapper, never()).updateById((ProductionProcessEntity) any());
        verify(recordMapper, never()).updateById((ProductionRecordEntity) any());
        ArgumentCaptor<LambdaUpdateWrapper<ProductionRecordEntity>> updateCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(recordMapper, times(1)).update(isNull(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().getSqlSet())
                .doesNotContain("printDevice", "packDevice", "deviceNo");
    }

    @Test
    void generateFlowCardExcel_updatesLatestFileWithoutCacheCondition() throws Exception {
        LocalDateTime generatedAt = LocalDateTime.of(2026, 8, 25, 10, 0);
        ProductionRecordEntity record = flowCardRecord(101L, 88L);
        record.setOrderId(201L);
        record.setFlowCardFileUrl("https://files/old-card.xlsx");
        record.setFlowCardGenerateTime(generatedAt);
        record.setContentUpdateTime(generatedAt.plusMinutes(1));
        when(recordMapper.selectById(101L)).thenReturn(record);
        when(productMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(processMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(designPackageMapper.selectById(1L)).thenReturn(pkg(1L, 201L));
        when(orderMainMapper.selectById(201L)).thenReturn(order(201L, ProductionConstants.ORDER_TYPE_MEDICAL));
        when(flowCardExcelBuilder.build(any())).thenReturn(new byte[] {1});
        when(fileService.uploadBytes(any(), anyString(), anyString()))
                .thenReturn(uploadedFile("https://files/new-card.xlsx"));
        when(recordMapper.update(isNull(), any())).thenReturn(1);

        recordService.generateFlowCardExcel(101L);

        ArgumentCaptor<LambdaUpdateWrapper<ProductionRecordEntity>> updateCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(recordMapper).update(isNull(), updateCaptor.capture());
        LambdaUpdateWrapper<ProductionRecordEntity> update = updateCaptor.getValue();
        assertThat(update.getSqlSet().replace("_", "").toLowerCase(java.util.Locale.ROOT))
                .contains("flowcardgeneratetime", "flowcardfileurl");
        assertThat(update.getParamNameValuePairs().values())
                .contains("https://files/new-card.xlsx")
                .doesNotContain(generatedAt);
    }

    @Test
    void submitBatchNo_advancesContentUpdateTimeWhenCurrentTimestampIsNotOlderThanNow() {
        LocalDateTime existingContentUpdateTime = LocalDateTime.now().plusSeconds(30).withNano(0);
        ProductionRecordEntity record = record(102L, 202L, FlowStatusEnum.PRINT_COMPLETED.getValue());
        record.setContentUpdateTime(existingContentUpdateTime);
        when(recordMapper.selectById(102L)).thenReturn(record);
        doReturn(1).when(recordMapper).updateById(any(ProductionRecordEntity.class));
        com.yigongbao.module.production.record.dto.SubmitBatchNoDTO dto =
                new com.yigongbao.module.production.record.dto.SubmitBatchNoDTO();

        recordService.submitBatchNo(102L, dto);

        ArgumentCaptor<ProductionRecordEntity> updateCaptor =
                ArgumentCaptor.forClass(ProductionRecordEntity.class);
        verify(recordMapper).updateById(updateCaptor.capture());
        assertEquals(existingContentUpdateTime.plusSeconds(1), updateCaptor.getValue().getContentUpdateTime());
    }

    @Test
    void triggerFlowAndSync_nullTransitionDoesNotWriteOrder() {
        when(flowFacade.executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class)))
                .thenReturn(null);

        recordService.triggerFlowAndSync(10L, FlowActionEnum.COMPLETE_PRINT);

        verify(recordMapper, never()).updateById(any(ProductionRecordEntity.class));
    }

    @Test
    void triggerFlowAndSync_writesTransitionToOrder() {
        TransitionResult result = mock(TransitionResult.class);
        when(result.getTargetPhase()).thenReturn(30);
        when(result.getFinalStatus()).thenReturn(FlowStatusEnum.PRINT_COMPLETED.getValue());
        when(flowFacade.executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class)))
                .thenReturn(result);

        recordService.triggerFlowAndSync(10L, FlowActionEnum.COMPLETE_PRINT);

        verify(orderMainMapper).updateById(argThat((OrderMainEntity order) ->
                order.getId().equals(10L)
                        && order.getPhase().equals(30)
                        && order.getStatus().equals(FlowStatusEnum.PRINT_COMPLETED.getValue())));
    }

    @Test
    void triggerFlowAndSync_ignoresRejectedTransition() {
        when(flowFacade.executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class)))
                .thenThrow(new BusinessException(ErrorCodeEnum.ORDER_STATUS_TRANSITION_ERROR));

        recordService.triggerFlowAndSync(10L, FlowActionEnum.COMPLETE_PRINT);

        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
    }

    // ---- getByRecordNo ----

    @Test
    void getByRecordNo_notFound_throwsException() {
        when(recordMapper.selectDetailByRecordNo("REC-X")).thenReturn(null);
        assertEquals(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> recordService.getByRecordNo("REC-X")).getCode());
    }

    @Test
    void getByRecordNo_found_delegatesToGetRecordDetail() {
        ProductionRecordEntity record = new ProductionRecordEntity();
        record.setId(5L);
        record.setRecordNo("REC-005");
        record.setFlowCardFileUrl("/flow-card.xlsx");
        record.setFlowCardGenerateTime(java.time.LocalDateTime.now());
        record.setContentUpdateTime(record.getFlowCardGenerateTime());
        when(recordMapper.selectDetailByRecordNo("REC-005")).thenReturn(record);
        when(productMapper.selectList(any())).thenReturn(Collections.emptyList());

        record.setProcessingCenterId(88L);
        try (var stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            assertEquals("REC-005", recordService.getByRecordNo("REC-005").getRecordNo());
        }
    }

    @Test
    void generateBatchNo_existingRecord_returnsPreviewWithoutPersisting() {
        ProductionRecordEntity record = new ProductionRecordEntity();
        record.setId(20L);
        when(recordMapper.selectById(20L)).thenReturn(record);
        when(codeGeneratorService.generate(ProductionConstants.PRODUCTION_BATCH_NO)).thenReturn("260717");

        assertEquals("260717", recordService.generateBatchNo(20L));

        verify(codeGeneratorService).generate(ProductionConstants.PRODUCTION_BATCH_NO);
        verify(recordMapper, never()).updateById(org.mockito.ArgumentMatchers.<ProductionRecordEntity>any());
    }

    @Test
    void submitBatchNo_doesNotAllowClientToOverwriteProductionBatch() {
        ProductionRecordEntity record = new ProductionRecordEntity();
        record.setId(21L);
        record.setProductionBatchNo("260901");
        when(recordMapper.selectById(21L)).thenReturn(record);
        doReturn(1).when(recordMapper).updateById(
                org.mockito.ArgumentMatchers.<ProductionRecordEntity>any());
        com.yigongbao.module.production.record.dto.SubmitBatchNoDTO dto =
                new com.yigongbao.module.production.record.dto.SubmitBatchNoDTO();
        dto.setProductionBatchNo("260717");
        dto.setMaterialBatchNo("MAT-01");

        recordService.submitBatchNo(21L, dto);

        var captor = org.mockito.ArgumentCaptor.forClass(ProductionRecordEntity.class);
        verify(recordMapper).updateById(captor.capture());
        assertEquals("260901", captor.getValue().getProductionBatchNo());
        assertEquals("MAT-01", captor.getValue().getMaterialBatchNo());
    }

    @Test
    void assignDevice_generatesBatchFromAssignmentDateAndUsesItForProductNumbers() {
        ProductionRecordEntity record = record(30L, 10L, FlowStatusEnum.PENDING_PRINT.getValue());
        record.setProductionBatchNo("260831");
        record.setPrintDeviceId(null);
        DeviceEntity printer = device(7L, DeviceTypeEnum.PRINTER_SLA.getCode(), 88L, "SLA-007");
        ProductionProductEntity product = new ProductionProductEntity();
        product.setId(301L);
        product.setProductionRecordId(30L);
        product.setProductName("定制式3D打印骨模型");
        AssignDeviceDTO dto = new AssignDeviceDTO();
        dto.setDeviceId(7L);
        AssignProductWeightDTO weight = new AssignProductWeightDTO();
        weight.setProductId(301L);
        weight.setWeight(new BigDecimal("1.20"));
        dto.setProductWeights(List.of(weight));

        when(deviceMapper.selectByIdForUpdate(7L)).thenReturn(printer);
        when(recordMapper.selectByIdForUpdate(30L)).thenReturn(record);
        OrderMainEntity assignedOrder = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        assignedOrder.setCenterId(88L);
        when(orderMainMapper.selectById(10L)).thenReturn(assignedOrder);
        when(productMapper.selectList(any())).thenReturn(List.of(product));
        when(productMapper.updateById(any(ProductionProductEntity.class))).thenReturn(1);
        when(processMapper.update(any(), any())).thenReturn(1);
        when(recordMapper.updateById(any(ProductionRecordEntity.class))).thenReturn(1);
        when(deviceUsageCounterService.incrementAndGet(eq(7L), any(LocalDate.class))).thenReturn(1);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            recordService.assignDevice(30L, dto);
        }

        ArgumentCaptor<ProductionRecordEntity> recordCaptor = ArgumentCaptor.forClass(ProductionRecordEntity.class);
        verify(recordMapper).updateById(recordCaptor.capture());
        assertEquals(LocalDate.now().format(DateTimeFormatter.ofPattern("yyMMdd")),
                recordCaptor.getValue().getProductionBatchNo());
        verify(productNumberService).generateFormalNumbers(30L, 7L, 1);
    }

    @Test
    void getDeviceConfig_existingRecord_copiesAssignedDeviceFields() {
        ProductionRecordEntity record = new ProductionRecordEntity();
        record.setId(22L);
        record.setMaterial("光敏树脂");
        record.setPrintDeviceId(3L);
        record.setPrintDeviceCode("SLA-003");
        record.setPrintDeviceName("打印机3");
        when(recordMapper.selectById(22L)).thenReturn(record);
        ProductionProcessEntity printProcess = new ProductionProcessEntity();
        printProcess.setProcessType("print");
        printProcess.setProcessParams("{\"layerHeight\":0.05}");
        when(processMapper.selectOne(any())).thenReturn(printProcess);

        var config = recordService.getDeviceConfig(22L);

        assertEquals(3L, config.getPrintDeviceId());
        assertEquals("SLA-003", config.getPrintDeviceCode());
        assertEquals("打印机3", config.getPrintDeviceName());
        assertEquals("光敏树脂", config.getMaterial());
        assertEquals("{\"layerHeight\":0.05}", config.getPrintParams());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<ProductionProcessEntity>> queryCaptor =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(processMapper).selectOne(queryCaptor.capture());
        LambdaQueryWrapper<ProductionProcessEntity> query = queryCaptor.getValue();
        String sqlSegment = query.getSqlSegment().toLowerCase().replace("_", "");
        assertTrue(sqlSegment.contains("productionrecordid"));
        assertTrue(sqlSegment.contains("processtype"));
        assertFalse(sqlSegment.contains("limit"));
        assertTrue(query.getParamNameValuePairs().containsValue(22L));
        assertTrue(query.getParamNameValuePairs().containsValue("print"));
    }

    @Test
    void getDeviceConfig_withoutPrintProcess_returnsNullPrintParams() {
        ProductionRecordEntity record = new ProductionRecordEntity();
        record.setId(23L);
        record.setMaterial("尼龙");
        when(recordMapper.selectById(23L)).thenReturn(record);
        when(processMapper.selectOne(any())).thenReturn(null);

        var config = recordService.getDeviceConfig(23L);

        assertEquals("尼龙", config.getMaterial());
        assertNull(config.getPrintParams());
    }

    @Test
    void getDeviceConfig_recordNotFound_throwsException() {
        when(recordMapper.selectById(99L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> recordService.getDeviceConfig(99L));

        assertEquals(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND.getCode(), exception.getCode());
        verify(processMapper, never()).selectOne(any());
    }

    @Test
    void listPrinters_ignoresProductionUsageAndUsesPhysicalAvailabilityFields() {
        UserEntity admin = new UserEntity();
        admin.setRoleCode(RoleCodeEnum.ADMIN.getCode());
        when(userMapper.selectById(1L)).thenReturn(admin);
        DeviceEntity free = device(1L);
        free.setConnectionStatus(1);
        free.setState(0);
        DeviceEntity active = device(2L);
        active.setConnectionStatus(1);
        active.setState(0);
        DeviceEntity working = device(3L);
        working.setConnectionStatus(1);
        working.setState(1);
        DeviceEntity offline = device(4L);
        offline.setConnectionStatus(0);
        offline.setState(0);
        List<DeviceEntity> devices = List.of(free, active, working, offline);
        when(deviceMapper.selectList(any())).thenReturn(devices);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            var result = recordService.listPrinters();

            assertEquals(1, result.size());
            var printers = result.get(0).getPrinters();
            assertEquals(List.of(0, 0, 1, 0), printers.stream().map(p -> p.getStatus()).toList());
            assertEquals(List.of("空闲", "空闲", "不可用", "空闲"),
                    printers.stream().map(p -> p.getStatusName()).toList());
            assertEquals(List.of(true, true, false, true),
                    printers.stream().map(p -> p.getAvailable()).toList());
            assertEquals("工作中", printers.get(2).getDeviceStateName());
            assertEquals(0, printers.get(3).getConnectionStatus());
        }

        verifyNoInteractions(usageChecker);
    }

    // ---- getQrCodeUrl ----

    @Test
    void getQrCodeUrl_recordNotFound_throwsException() {
        when(recordMapper.selectById(99L)).thenReturn(null);
        assertEquals(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> recordService.getQrCodeUrl(99L)).getCode());
    }

    @Test
    void getQrCodeUrl_found_returnsUrl() {
        ProductionRecordEntity record = new ProductionRecordEntity();
        record.setId(1L);
        record.setQrCodeUrl("data:image/png;base64,abc");
        when(recordMapper.selectById(1L)).thenReturn(record);
        assertEquals("data:image/png;base64,abc", recordService.getQrCodeUrl(1L));
    }

    @Test
    void firstClaimLocksParentBeforeChangingCard() {
        prepareDownloadClaim(productionWorker(1L, 88L, "生产中心A"));
        when(recordMapper.update(isNull(), any())).thenReturn(1);
        when(orderMainMapper.update(isNull(), any())).thenReturn(1);
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.downloadDataPackage(1L);
        }
        var locks = inOrder(orderMainMapper, recordMapper);
        locks.verify(orderMainMapper).selectByIdForUpdate(10L);
        locks.verify(recordMapper).update(isNull(), any());
    }

    // ---- downloadDataPackage ----

    @Test
    void downloadDataPackage_success_persistsProducerAndProcessingCenterSnapshot() {
        ProductionRecordEntity record = record(1L, 10L, FlowStatusEnum.DESIGN_COMPLETED.getValue());
        record.setDesignPackageId(1L);
        when(recordMapper.selectByIdForUpdate(1L)).thenReturn(record);
        when(recordMapper.update(isNull(), any())).thenReturn(1);
        when(designPackageMapper.selectById(1L)).thenReturn(pkg(1L, 10L));
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        order.setStatus(FlowStatusEnum.DESIGN_COMPLETED.getValue());
        when(orderMainMapper.selectByIdForUpdate(10L)).thenReturn(order);
        when(orderMainMapper.update(isNull(), any())).thenReturn(1);
        when(userMapper.selectById(1L)).thenReturn(productionWorker(1L, 88L, "生产中心A"));
        when(flowFacade.getAvailableActions(10L)).thenReturn(List.of("OTHER_ACTION"));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.downloadDataPackage(1L);
        }

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<ProductionRecordEntity>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(recordMapper).update(isNull(), captor.capture());

        LambdaUpdateWrapper<ProductionRecordEntity> update = captor.getValue();
        String normalizedSqlSet = update.getSqlSet().replace("_", "").toLowerCase();
        assertTrue(normalizedSqlSet.contains("producerid"), update.getSqlSet());
        assertTrue(normalizedSqlSet.contains("producername"), update.getSqlSet());
        assertTrue(normalizedSqlSet.contains("processingcenterid"), update.getSqlSet());
        assertTrue(normalizedSqlSet.contains("processingcentername"), update.getSqlSet());
        assertTrue(update.getParamNameValuePairs().containsValue(88L));
        assertTrue(update.getParamNameValuePairs().containsValue("生产中心A"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<OrderMainEntity>> orderCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(orderMainMapper).update(isNull(), orderCaptor.capture());
        assertTrue(orderCaptor.getValue().getParamNameValuePairs().containsValue(88L));
        assertTrue(orderCaptor.getValue().getParamNameValuePairs().containsValue("生产中心A"));
        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
    }

    @Test
    void downloadDataPackage_orderAlreadyAssigned_doesNotOverwriteExistingCenter() {
        prepareDownloadClaim(productionWorker(1L, 88L, "生产中心A"));
        when(recordMapper.update(isNull(), any())).thenReturn(1);
        when(orderMainMapper.update(isNull(), any())).thenReturn(0);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.downloadDataPackage(1L);
        }

        verify(orderMainMapper).updateById(argThat((OrderMainEntity update) ->
                update.getCenterId() == null
                        && update.getCenterName() == null
                        && Long.valueOf(1L).equals(update.getProducerId())));
    }

    @Test
    void downloadDataPackage_currentUserMissing_rejectsBeforeClaimUpdate() {
        prepareDownloadClaim(null);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> recordService.downloadDataPackage(1L));
            assertEquals(ErrorCodeEnum.USER_NOT_FOUND.getCode(), exception.getCode());
        }

        verify(recordMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
    }

    @Test
    void downloadDataPackage_centerIdMissing_rejectsBeforeClaimUpdate() {
        prepareDownloadClaim(productionWorker(1L, null, "生产中心A"));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> recordService.downloadDataPackage(1L));
            assertEquals(ErrorCodeEnum.PROCESSING_CENTER_NOT_FOUND.getCode(), exception.getCode());
        }

        verify(recordMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
    }

    @Test
    void downloadDataPackage_centerNameBlank_rejectsBeforeClaimUpdate() {
        prepareDownloadClaim(productionWorker(1L, 88L, "  "));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> recordService.downloadDataPackage(1L));
            assertEquals(ErrorCodeEnum.PROCESSING_CENTER_NOT_FOUND.getCode(), exception.getCode());
        }

        verify(recordMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
    }

    @Test
    void downloadDataPackage_sameUserRepeatedClaim_doesNotUpdateOrder() {
        prepareDownloadClaim(productionWorker(1L, 88L, "生产中心A"));
        when(recordMapper.update(isNull(), any())).thenReturn(0);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> recordService.downloadDataPackage(1L));
            assertEquals(ErrorCodeEnum.PRODUCTION_RECORD_ALREADY_CLAIMED.getCode(), exception.getCode());
        }

        verify(orderMainMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
    }

    @Test
    void downloadDataPackage_alreadyClaimed_returnsUrlWithoutReclaiming() {
        ProductionRecordEntity record = record(1L, 10L, FlowStatusEnum.PENDING_PRINT.getValue());
        record.setProcessingCenterId(88L);
        record.setDesignPackageId(1L);
        when(recordMapper.selectByIdForUpdate(1L)).thenReturn(record);

        DesignPackageEntity designPackage = pkg(1L, 10L);
        designPackage.setFileUrl("https://file/ORD-001/package.zip");
        designPackage.setFileId("package-file-id");
        when(fileService.createDisplayUrl("package-file-id", "https://file/ORD-001/package.zip", "YG000001-001.zip"))
                .thenReturn("/files/display/opaque-token");
        when(designPackageMapper.selectById(1L)).thenReturn(designPackage);

        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        order.setStatus(FlowStatusEnum.PENDING_PRINT.getValue());
        when(orderMainMapper.selectByIdForUpdate(10L)).thenReturn(order);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);

            assertEquals("/files/display/opaque-token", recordService.downloadDataPackage(1L));
        }

        verify(recordMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void downloadDataPackage_cancelledRecordDoesNotUseRedownloadBranch() {
        ProductionRecordEntity record = record(1L, 10L, FlowStatusEnum.CANCELLED.getValue());
        record.setDesignPackageId(1L);
        when(recordMapper.selectByIdForUpdate(1L)).thenReturn(record);
        when(designPackageMapper.selectById(1L)).thenReturn(pkg(1L, 10L));
        when(orderMainMapper.selectByIdForUpdate(10L)).thenReturn(order(10L, ProductionConstants.ORDER_TYPE_MEDICAL));
        when(userMapper.selectById(1L)).thenReturn(productionWorker(1L, 88L, "生产中心A"));
        when(recordMapper.update(isNull(), any())).thenReturn(0);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);

            BusinessException exception = assertThrows(BusinessException.class,
                    () -> recordService.downloadDataPackage(1L));
            assertEquals(ErrorCodeEnum.PRODUCTION_RECORD_ALREADY_CLAIMED.getCode(), exception.getCode());
        }
    }

    @Test
    void downloadDataPackage_differentCenterLosesClaim_doesNotOverwriteWinner() {
        prepareDownloadClaim(productionWorker(2L, 99L, "生产中心B"));
        when(userMapper.selectById(2L)).thenReturn(productionWorker(2L, 99L, "生产中心B"));
        when(recordMapper.update(isNull(), any())).thenReturn(0);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> recordService.downloadDataPackage(1L));
            assertEquals(ErrorCodeEnum.PRODUCTION_RECORD_ALREADY_CLAIMED.getCode(), exception.getCode());
        }

        verify(orderMainMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
    }

    @Test
    void downloadDataPackage_designPackageNotFound_throwsException() {
        when(recordMapper.selectByIdForUpdate(1L)).thenReturn(record(1L, 10L, FlowStatusEnum.DESIGN_COMPLETED.getValue()));
        when(designPackageMapper.selectById(1L)).thenReturn(null);
        assertEquals(ErrorCodeEnum.DESIGN_PACKAGE_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> recordService.downloadDataPackage(1L)).getCode());
    }

    @Test
    void downloadDataPackage_orderNotFound_throwsException() {
        ProductionRecordEntity record = record(1L, 10L, FlowStatusEnum.DESIGN_COMPLETED.getValue());
        record.setDesignPackageId(1L);
        when(recordMapper.selectByIdForUpdate(1L)).thenReturn(record);
        when(designPackageMapper.selectById(1L)).thenReturn(pkg(1L, 10L));
        when(orderMainMapper.selectByIdForUpdate(10L)).thenReturn(null);
        assertEquals(ErrorCodeEnum.ORDER_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> recordService.downloadDataPackage(1L)).getCode());
    }

    @Test
    void downloadDataPackage_alreadyPendingPrint_doesNotTriggerFlow() {
        ProductionRecordEntity record = record(1L, 10L, FlowStatusEnum.PENDING_PRINT.getValue());
        record.setProcessingCenterId(88L);
        record.setDesignPackageId(1L);
        when(recordMapper.selectByIdForUpdate(1L)).thenReturn(record);
        when(designPackageMapper.selectById(1L)).thenReturn(pkg(1L, 10L));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.downloadDataPackage(1L);
        }

        verify(recordMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
        verify(flowFacade, never()).executeFlow(any(), any(), any());
    }

    @Test
    void downloadDataPackage_alreadyPendingPrint_doesNotTriggerFlowEvenWhenAvailable() {
        ProductionRecordEntity record = record(1L, 10L, FlowStatusEnum.PENDING_PRINT.getValue());
        record.setProcessingCenterId(88L);
        record.setDesignPackageId(1L);
        when(recordMapper.selectByIdForUpdate(1L)).thenReturn(record);
        when(designPackageMapper.selectById(1L)).thenReturn(pkg(1L, 10L));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.downloadDataPackage(1L);
        }

        verify(recordMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).update(any(), any());
        verify(orderMainMapper, never()).updateById(any(OrderMainEntity.class));
        verify(flowFacade, never()).executeFlow(any(), any(), any());
    }

    // ---- triggerFlowIfAllReach ----

    @Test
    void triggerFlowIfAllReach_totalActiveZero_doesNotTrigger() {
        when(recordMapper.selectCount(any())).thenReturn(0L);
        recordService.triggerFlowIfAllReach(10L, FlowStatusEnum.PRINT_COMPLETED.getValue(), FlowActionEnum.COMPLETE_PRINT);
        verify(flowFacade, never()).executeFlow(any(), any(), any());
    }

    @Test
    void triggerFlowIfAllReach_notAllReached_doesNotTrigger() {
        when(recordMapper.selectCount(any())).thenReturn(3L).thenReturn(2L);
        recordService.triggerFlowIfAllReach(10L, FlowStatusEnum.PRINT_COMPLETED.getValue(), FlowActionEnum.COMPLETE_PRINT);
        verify(flowFacade, never()).executeFlow(any(), any(), any());
    }

    @Test
    void triggerFlowIfAllReach_allReached_triggersFlow() {
        when(recordMapper.selectCount(any())).thenReturn(2L).thenReturn(2L);
        TransitionResult result = buildResult();
        when(flowFacade.executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class))).thenReturn(result);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.triggerFlowIfAllReach(10L, FlowStatusEnum.PRINT_COMPLETED.getValue(), FlowActionEnum.COMPLETE_PRINT);
        }

        verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class));
    }

    // ---- reconcileOrderProductionStatus ----

    @Test
    void reconcileOrderProductionStatus_orderStillDesignCompleted_replaysDownloadAndPrintActions() {
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        order.setStatus(FlowStatusEnum.DESIGN_COMPLETED.getValue());
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        when(recordMapper.selectList(any())).thenReturn(List.of(
                record(1L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(2L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(3L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(4L, 10L, FlowStatusEnum.PRINT_COMPLETED.getValue())
        ));
        when(flowFacade.executeFlow(eq(10L), any(FlowActionEnum.class), any(FlowOperator.class)))
                .thenAnswer(invocation -> resultForAction(invocation.getArgument(1)));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.reconcileOrderProductionStatus(10L);
        }

        InOrder inOrder = inOrder(flowFacade);
        inOrder.verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.DOWNLOAD_DATA_PACKAGE), any(FlowOperator.class));
        inOrder.verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.START_PRINT), any(FlowOperator.class));
        inOrder.verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class));
    }

    @Test
    void reconcileOrderProductionStatus_orderBehindPrintCompleted_replaysStartAndCompletePrint() {
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        order.setStatus(FlowStatusEnum.PENDING_PRINT.getValue());
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        when(recordMapper.selectList(any())).thenReturn(List.of(
                record(1L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(2L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(3L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(4L, 10L, FlowStatusEnum.PRINT_COMPLETED.getValue())
        ));
        when(flowFacade.executeFlow(eq(10L), any(FlowActionEnum.class), any(FlowOperator.class)))
                .thenAnswer(invocation -> resultForAction(invocation.getArgument(1)));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.reconcileOrderProductionStatus(10L);
        }

        verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.START_PRINT), any(FlowOperator.class));
        verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class));
    }

    @Test
    void reconcileOrderProductionStatus_stopsWhenIntermediateFlowTransitionFails() {
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        order.setStatus(FlowStatusEnum.PENDING_PRINT.getValue());
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        when(recordMapper.selectList(any())).thenReturn(List.of(
                record(1L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(2L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(3L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(4L, 10L, FlowStatusEnum.PRINT_COMPLETED.getValue())
        ));
        when(flowFacade.executeFlow(eq(10L), eq(FlowActionEnum.START_PRINT), any(FlowOperator.class)))
                .thenThrow(new BusinessException(ErrorCodeEnum.ORDER_STATUS_TRANSITION_ERROR));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.reconcileOrderProductionStatus(10L);
        }

        verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.START_PRINT), any(FlowOperator.class));
        verify(flowFacade, never()).executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class));
    }

    @Test
    void reconcileOrderProductionStatus_orderBehindPrinting_replaysStartPrintOnly() {
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        order.setStatus(FlowStatusEnum.PENDING_PRINT.getValue());
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        when(recordMapper.selectList(any())).thenReturn(List.of(
                record(1L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(2L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(3L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue()),
                record(4L, 10L, FlowStatusEnum.PRINTING.getValue())
        ));
        when(flowFacade.executeFlow(eq(10L), any(FlowActionEnum.class), any(FlowOperator.class)))
                .thenAnswer(invocation -> resultForAction(invocation.getArgument(1)));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.reconcileOrderProductionStatus(10L);
        }

        verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.START_PRINT), any(FlowOperator.class));
        verify(flowFacade, never()).executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class));
    }

    @Test
    void reconcileOrderProductionStatus_ignoresInactiveRecordsWhenCalculatingMinimumStatus() {
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        order.setStatus(FlowStatusEnum.PRINTING.getValue());
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        when(recordMapper.selectList(any())).thenReturn(List.of(
                record(1L, 10L, FlowStatusEnum.CANCELLED.getValue()),
                record(2L, 10L, FlowStatusEnum.PRINT_FAILED.getValue()),
                record(3L, 10L, FlowStatusEnum.REWORK.getValue()),
                record(4L, 10L, FlowStatusEnum.PRINT_COMPLETED.getValue())
        ));
        when(flowFacade.executeFlow(eq(10L), any(FlowActionEnum.class), any(FlowOperator.class)))
                .thenAnswer(invocation -> resultForAction(invocation.getArgument(1)));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            mockStp(stp);
            recordService.reconcileOrderProductionStatus(10L);
        }

        verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any(FlowOperator.class));
    }

    @Test
    void laterAppendAggregationExcludesOriginalAndInitialDesignBatches() {
        when(recordMapper.selectLatestDispatchedAppendId(10L)).thenReturn(70L);
        when(recordMapper.selectInitialDesignBatchIds(10L)).thenReturn(List.of(40L));
        when(recordMapper.selectCount(any())).thenReturn(0L);
        recordService.triggerFlowIfAllReach(10L, 70L, 5010, FlowActionEnum.START_POST_PROCESSING);

        ArgumentCaptor<LambdaQueryWrapper<ProductionRecordEntity>> scope = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(recordMapper).selectCount(scope.capture());
        assertThat(scope.getValue().getSqlSegment()).doesNotContain("IS NULL");
        assertThat(scope.getValue().getParamNameValuePairs().values()).contains(70L).doesNotContain(40L);
    }

    @Test
    void initialDesignAppendIncludesOriginalAndInitialBatchesInAggregation() {
        when(recordMapper.selectInitialDesignBatchIds(10L)).thenReturn(List.of(40L));
        when(recordMapper.selectCount(any())).thenReturn(0L);
        recordService.triggerFlowIfAllReach(10L, 40L, 5010, FlowActionEnum.START_POST_PROCESSING);

        ArgumentCaptor<LambdaQueryWrapper<ProductionRecordEntity>> scope = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(recordMapper).selectCount(scope.capture());
        assertThat(scope.getValue().getSqlSegment()).contains("IS NULL", " OR ");
        assertThat(scope.getValue().getParamNameValuePairs().values()).contains(40L);
    }

    @Test
    void mixedHandoffFinishesProductionWhenBothCardsHaveReachedQuality() {
        when(recordMapper.selectLatestDispatchedAppendId(10L)).thenReturn(70L);
        var order = order(10L, ProductionConstants.ORDER_TYPE_NON_MEDICAL);
        order.setStatus(FlowStatusEnum.QC_IN_PROGRESS.getValue());
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        order.setProductionEndTime(LocalDateTime.of(2026, 11, 24, 10, 0));
        var medical = record(1L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue());
        medical.setOrderType(1);
        medical.setPostProcessingEndTime(LocalDateTime.of(2026, 11, 25, 10, 0));
        var nonMedical = record(2L, 10L, FlowStatusEnum.PRINTING.getValue());
        nonMedical.setOrderType(2);
        when(recordMapper.selectList(any())).thenReturn(List.of(medical, nonMedical));

        recordService.reconcileOrderProductionStatus(10L, 70L);
        verify(orderMainMapper, never()).update(isNull(), any());

        nonMedical.setPrintFinishTime(LocalDateTime.of(2026, 11, 25, 11, 0));
        nonMedical.setStatus(FlowStatusEnum.QC_IN_PROGRESS.getValue());
        recordService.reconcileOrderProductionStatus(10L, 70L);
        ArgumentCaptor<LambdaUpdateWrapper<OrderMainEntity>> update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(orderMainMapper).update(isNull(), update.capture());
        assertThat(update.getValue().getSqlSet().replace("_", "")).containsIgnoringCase("productionEndTime");
        assertThat(update.getValue().getParamNameValuePairs().values()).contains(nonMedical.getPrintFinishTime());
        order.setProductionEndTime(nonMedical.getPrintFinishTime().plusHours(1));
        recordService.reconcileOrderProductionStatus(10L, 70L);
        verify(orderMainMapper, times(1)).update(isNull(), any());
    }

    @Test
    void nonMedicalReconciliationUsesActualTransitionResultAcrossTwoCards() {
        when(recordMapper.selectLatestDispatchedAppendId(10L)).thenReturn(42L);
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_NON_MEDICAL);
        order.setStatus(FlowStatusEnum.PRINTING.getValue());
        when(orderMainMapper.selectById(10L)).thenReturn(order);
        var first = record(1L, 10L, FlowStatusEnum.QC_IN_PROGRESS.getValue());
        var second = record(2L, 10L, FlowStatusEnum.PRINTING.getValue());
        when(recordMapper.selectList(any())).thenReturn(List.of(first, second));

        recordService.reconcileOrderProductionStatus(10L, 42L);
        verifyNoInteractions(flowFacade);
        second.setStatus(FlowStatusEnum.QC_IN_PROGRESS.getValue());
        when(flowFacade.executeFlow(eq(10L), any(FlowActionEnum.class), any(FlowOperator.class)))
                .thenAnswer(invocation -> {
                    FlowActionEnum action = invocation.getArgument(1);
                    if (action == FlowActionEnum.START_POST_PROCESSING) {
                        TransitionResult result = mock(TransitionResult.class);
                        when(result.getFinalStatus()).thenReturn(FlowStatusEnum.QC_IN_PROGRESS.getValue());
                        return result;
                    }
                    return resultForAction(action);
                });
        recordService.reconcileOrderProductionStatus(10L, 42L);
        var sequence = org.mockito.Mockito.inOrder(flowFacade);
        sequence.verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_PRINT), any());
        sequence.verify(flowFacade).executeFlow(eq(10L), eq(FlowActionEnum.START_POST_PROCESSING), any());
        verify(flowFacade, never()).executeFlow(eq(10L), eq(FlowActionEnum.COMPLETE_POST_PROCESSING), any());
    }

    // ---- getColumnConfig ----

    @Test
    void getColumnConfig_userHasConfig_returnsUserConfig() throws Exception {
        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setProductionColumnSettings("{\"columns\":[{\"field\":\"recordNo\",\"visible\":true}]}");

        ProductionColumnConfigVO expectedConfig = new ProductionColumnConfigVO();
        expectedConfig.setVersion(com.yigongbao.common.constant.ColumnConfigConstants.CURRENT_VERSION);
        ProductionColumnConfigVO.ColumnItemVO item = new ProductionColumnConfigVO.ColumnItemVO();
        item.setField("recordNo");
        item.setVisible(true);
        expectedConfig.setColumns(List.of(item));

        when(userService.getById(1L)).thenReturn(user);
        when(objectMapper.readValue(anyString(), eq(ProductionColumnConfigVO.class))).thenReturn(expectedConfig);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            ProductionColumnConfigVO result = recordService.getColumnConfig();

            assertNotNull(result);
            assertEquals(1, result.getColumns().size());
            assertEquals("recordNo", result.getColumns().get(0).getField());
            verify(configService, never()).getConfigValue(any());
        }
    }

    @Test
    void getColumnConfig_userConfigInvalid_fallbackToSystemConfig() throws Exception {
        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setProductionColumnSettings("invalid json");

        ProductionColumnConfigVO systemConfig = new ProductionColumnConfigVO();
        when(userService.getById(1L)).thenReturn(user);
        when(objectMapper.readValue("invalid json", ProductionColumnConfigVO.class))
            .thenThrow(new com.fasterxml.jackson.core.JsonProcessingException("parse error") {});
        when(configService.getConfigValue(SystemConfigKeyEnum.PRODUCTION_COLUMN_CONFIG.getKey()))
            .thenReturn("{\"columns\":[]}");
        when(objectMapper.readValue("{\"columns\":[]}", ProductionColumnConfigVO.class)).thenReturn(systemConfig);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            ProductionColumnConfigVO result = recordService.getColumnConfig();

            assertNotNull(result);
            verify(configService).getConfigValue(SystemConfigKeyEnum.PRODUCTION_COLUMN_CONFIG.getKey());
        }
    }

    @Test
    void getColumnConfig_noUserConfig_returnsSystemConfig() throws Exception {
        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setProductionColumnSettings(null);

        ProductionColumnConfigVO systemConfig = new ProductionColumnConfigVO();
        when(userService.getById(1L)).thenReturn(user);
        when(configService.getConfigValue(SystemConfigKeyEnum.PRODUCTION_COLUMN_CONFIG.getKey()))
            .thenReturn("{\"columns\":[]}");
        when(objectMapper.readValue("{\"columns\":[]}", ProductionColumnConfigVO.class)).thenReturn(systemConfig);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            ProductionColumnConfigVO result = recordService.getColumnConfig();

            assertNotNull(result);
            verify(configService).getConfigValue(SystemConfigKeyEnum.PRODUCTION_COLUMN_CONFIG.getKey());
        }
    }

    @Test
    void getColumnConfig_systemConfigEmpty_returnsEmptyConfig() throws Exception {
        UserEntity user = new UserEntity();
        user.setId(1L);

        when(userService.getById(1L)).thenReturn(user);
        when(configService.getConfigValue(SystemConfigKeyEnum.PRODUCTION_COLUMN_CONFIG.getKey())).thenReturn("");

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            ProductionColumnConfigVO result = recordService.getColumnConfig();

            assertNotNull(result);
            assertNull(result.getColumns());
        }
    }

    // ---- saveColumnConfig ----

    @Test
    void saveColumnConfig_userNotFound_throwsException() {
        when(userService.getById(1L)).thenReturn(null);

        SaveProductionColumnConfigDTO dto = new SaveProductionColumnConfigDTO();

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            BusinessException ex = assertThrows(BusinessException.class,
                () -> recordService.saveColumnConfig(dto));
            assertEquals(ErrorCodeEnum.DATA_NOT_FOUND.getCode(), ex.getCode());
        }
    }

    @Test
    void saveColumnConfig_success_savesUserConfig() throws Exception {
        UserEntity user = new UserEntity();
        user.setId(1L);

        SaveProductionColumnConfigDTO dto = new SaveProductionColumnConfigDTO();
        SaveProductionColumnConfigDTO.ColumnItemDTO item = new SaveProductionColumnConfigDTO.ColumnItemDTO();
        item.setField("recordNo");
        item.setLabel("流转卡编号");
        item.setVisible(true);
        item.setSort(1);
        dto.setColumns(List.of(item));

        when(userService.getById(1L)).thenReturn(user);
        when(objectMapper.writeValueAsString(any())).thenReturn("{\"columns\":[]}");

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            recordService.saveColumnConfig(dto);

            verify(userService).updateById(argThat(u -> {
                UserEntity entity = (UserEntity) u;
                return "{\"columns\":[]}".equals(entity.getProductionColumnSettings());
            }));
        }
    }

    @Test
    void saveColumnConfig_serializationFails_throwsException() throws Exception {
        UserEntity user = new UserEntity();
        user.setId(1L);

        SaveProductionColumnConfigDTO dto = new SaveProductionColumnConfigDTO();
        when(userService.getById(1L)).thenReturn(user);
        when(objectMapper.writeValueAsString(any()))
            .thenThrow(new com.fasterxml.jackson.core.JsonProcessingException("error") {});

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            BusinessException ex = assertThrows(BusinessException.class,
                () -> recordService.saveColumnConfig(dto));
            assertEquals(ErrorCodeEnum.SYSTEM_ERROR.getCode(), ex.getCode());
        }
    }

    @Test
    void saveColumnConfig_emptyColumns_success() throws Exception {
        UserEntity user = new UserEntity();
        user.setId(1L);

        SaveProductionColumnConfigDTO dto = new SaveProductionColumnConfigDTO();
        dto.setColumns(Collections.emptyList());

        when(userService.getById(1L)).thenReturn(user);
        when(objectMapper.writeValueAsString(any())).thenReturn("{\"columns\":[]}");

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertDoesNotThrow(() -> recordService.saveColumnConfig(dto));
            verify(userService).updateById(any());
        }
    }

    @Test
    void saveColumnConfig_nullColumns_success() throws Exception {
        UserEntity user = new UserEntity();
        user.setId(1L);

        SaveProductionColumnConfigDTO dto = new SaveProductionColumnConfigDTO();
        dto.setColumns(null);

        when(userService.getById(1L)).thenReturn(user);
        when(objectMapper.writeValueAsString(any())).thenReturn("{\"columns\":null}");

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertDoesNotThrow(() -> recordService.saveColumnConfig(dto));
        }
    }

    // ---- helpers ----

    private DesignPackageEntity pkg(Long id, Long orderId) {
        DesignPackageEntity p = new DesignPackageEntity();
        p.setId(id);
        p.setOrderId(orderId);
        p.setPackageCode("ORD-001-001");
        p.setFileName("ORD-001-001.zip");
        p.setPackageSeq(1);
        p.setFileUrl("https://file/package.zip");
        return p;
    }

    private OrderMainEntity order(Long id, Integer orderType) {
        OrderMainEntity o = new OrderMainEntity();
        o.setId(id);
        o.setOrderCode("ORD-001");
        o.setPublicOrderCode("YG000001");
        o.setOrderType(orderType);
        return o;
    }

    private ProductionRecordEntity record(Long id, Long orderId, Integer status) {
        ProductionRecordEntity r = new ProductionRecordEntity();
        r.setId(id);
        r.setOrderId(orderId);
        r.setDesignPackageId(1L);
        r.setStatus(status);
        return r;
    }

    private Object queryParamByColumn(LambdaQueryWrapper<DeviceEntity> query, String column) {
        String sqlSegment = query.getSqlSegment().replace("_", "");
        Matcher matcher = Pattern.compile("(?i)(?:`)?" + Pattern.quote(column)
                + "(?:`)?\\s*=\\s*#\\{ew\\.paramNameValuePairs\\.([^}]+)}")
                .matcher(sqlSegment);
        assertThat(matcher.find())
                .as("SQL should bind a parameter for column %s: %s", column, sqlSegment)
                .isTrue();
        return query.getParamNameValuePairs().get(matcher.group(1));
    }

    private ProductionRecordEntity flowCardRecord(Long id, Long processingCenterId) {
        ProductionRecordEntity record = record(id, 10L, FlowStatusEnum.PRINT_COMPLETED.getValue());
        record.setRecordNo("REC-" + id);
        record.setProcessingCenterId(processingCenterId);
        return record;
    }

    private ProductionProcessEntity process(String processType, String deviceNo, String secondaryDeviceNo) {
        ProductionProcessEntity process = new ProductionProcessEntity();
        process.setProcessType(processType);
        process.setDeviceNo(deviceNo);
        process.setSecondaryDeviceNo(secondaryDeviceNo);
        return process;
    }

    private FlowCardExcelBuilder.BuildContext generateFlowCardContext(
            ProductionRecordEntity record, List<ProductionProcessEntity> processes) throws Exception {
        return generateFlowCardContext(record, processes, record.getOrderType());
    }

    private FlowCardExcelBuilder.BuildContext generateFlowCardContext(
            ProductionRecordEntity record, List<ProductionProcessEntity> processes,
            Integer orderType) throws Exception {
        when(recordMapper.selectById(record.getId())).thenReturn(record);
        when(productMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(processMapper.selectList(any())).thenReturn(processes);
        when(orderMainMapper.selectById(record.getOrderId())).thenReturn(order(record.getOrderId(), orderType));
        when(flowCardExcelBuilder.build(any())).thenReturn(new byte[] {1});
        com.yigongbao.module.basic.file.vo.FileVO uploadedFile = new com.yigongbao.module.basic.file.vo.FileVO();
        uploadedFile.setFileUrl("https://files/card.xlsx");
        when(fileService.uploadBytes(any(), anyString(), anyString())).thenReturn(uploadedFile);

        recordService.generateFlowCardExcel(record.getId());

        ArgumentCaptor<FlowCardExcelBuilder.BuildContext> contextCaptor =
                ArgumentCaptor.forClass(FlowCardExcelBuilder.BuildContext.class);
        verify(flowCardExcelBuilder).build(contextCaptor.capture());
        return contextCaptor.getValue();
    }

    private void prepareDownloadClaim(UserEntity currentUser) {
        ProductionRecordEntity record = record(1L, 10L, FlowStatusEnum.DESIGN_COMPLETED.getValue());
        record.setDesignPackageId(1L);
        when(recordMapper.selectByIdForUpdate(1L)).thenReturn(record);
        when(designPackageMapper.selectById(1L)).thenReturn(pkg(1L, 10L));
        OrderMainEntity order = order(10L, ProductionConstants.ORDER_TYPE_MEDICAL);
        order.setStatus(FlowStatusEnum.DESIGN_COMPLETED.getValue());
        when(orderMainMapper.selectByIdForUpdate(10L)).thenReturn(order);
        when(userMapper.selectById(1L)).thenReturn(currentUser);
        when(flowFacade.getAvailableActions(10L)).thenReturn(List.of("OTHER_ACTION"));
    }

    private UserEntity productionWorker(Long id, Long centerId, String centerName) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setRealName("生产员A");
        user.setRoleCode(RoleCodeEnum.PRODUCTION_WORKER.getCode());
        user.setCenterId(centerId);
        user.setCenterName(centerName);
        return user;
    }

    private DeviceEntity device(Long id) {
        DeviceEntity d = new DeviceEntity();
        d.setId(id);
        d.setDeviceType(DeviceTypeEnum.PRINTER_SLA.getCode());
        d.setDeviceId("DEV-001");
        d.setDeviceName("打印机A");
        d.setCenterId(1L);
        d.setCenterName("加工中心A");
        return d;
    }

    private DeviceEntity device(Long id, String deviceType, Long centerId, String deviceNo) {
        DeviceEntity d = device(id);
        d.setDeviceType(deviceType);
        d.setCenterId(centerId);
        d.setDeviceId(deviceNo);
        return d;
    }

    private com.yigongbao.module.basic.file.vo.FileVO uploadedFile(String fileUrl) {
        com.yigongbao.module.basic.file.vo.FileVO file =
                new com.yigongbao.module.basic.file.vo.FileVO();
        file.setFileUrl(fileUrl);
        return file;
    }

    private TransitionResult buildResult() {
        TransitionResult r = mock(TransitionResult.class);
        when(r.getTargetPhase()).thenReturn(1);
        when(r.getFinalStatus()).thenReturn(2);
        return r;
    }

    private TransitionResult resultForAction(FlowActionEnum action) {
        Map<FlowActionEnum, Integer> finalStatuses = Map.of(
                FlowActionEnum.DOWNLOAD_DATA_PACKAGE, FlowStatusEnum.PENDING_PRINT.getValue(),
                FlowActionEnum.START_PRINT, FlowStatusEnum.PRINTING.getValue(),
                FlowActionEnum.COMPLETE_PRINT, FlowStatusEnum.PRINT_COMPLETED.getValue(),
                FlowActionEnum.START_POST_PROCESSING, FlowStatusEnum.POST_PROCESSING.getValue(),
                FlowActionEnum.COMPLETE_POST_PROCESSING, FlowStatusEnum.QC_IN_PROGRESS.getValue(),
                FlowActionEnum.QC_PASS, FlowStatusEnum.PACKING.getValue(),
                FlowActionEnum.COMPLETE_PACKING, FlowStatusEnum.PENDING_WAREHOUSE_IN.getValue(),
                FlowActionEnum.COMPLETE_WAREHOUSE_IN, FlowStatusEnum.WAREHOUSED.getValue(),
                FlowActionEnum.COMPLETE_WAREHOUSE_OUT, FlowStatusEnum.WAREHOUSE_OUT.getValue()
        );
        TransitionResult r = mock(TransitionResult.class);
        when(r.getTargetPhase()).thenReturn(1);
        when(r.getFinalStatus()).thenReturn(finalStatuses.get(action));
        return r;
    }

    private TransitionResult mockResult() {
        return buildResult();
    }

    private void mockStp(MockedStatic<StpUtil> stp) {
        stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
        SaSession session = mock(SaSession.class);
        when(session.get("username")).thenReturn("testUser");
        when(session.get("permissions")).thenReturn(List.of("manufacture:View", "manufacture:Download", "design:View"));
        stp.when(StpUtil::getSession).thenReturn(session);
    }
}
