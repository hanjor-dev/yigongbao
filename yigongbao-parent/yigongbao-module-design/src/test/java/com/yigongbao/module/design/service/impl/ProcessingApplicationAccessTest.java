package com.yigongbao.module.design.service.impl;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO;
import com.yigongbao.module.design.entity.*;
import com.yigongbao.module.design.helper.DesignQueryHelper;
import com.yigongbao.module.design.mapper.*;
import com.yigongbao.module.design.vo.ProcessingApplicationVO;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.order.service.OrderCancelApplyService;
import java.time.*;
import java.util.*;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.*;
import org.mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessingApplicationAccessTest {
    private final OrderMainMapper orders = mock();
    private final DesignPackageMapper packages = mock();
    private final DesignPackageFileMapper packageFiles = mock();
    private final DesignPackageBatchMapper batches = mock();
    private final ProcessingApplicationMapper apps = mock();
    private final ProcessingApplicationItemMapper rows = mock();
    private final DesignProductMapper oldProducts = mock();
    private final DesignProductFileMapper oldFiles = mock();
    private final OrderCancelApplyService cancellations = mock();
    private final ProcessingApplicationDocuments documents = mock();
    private final com.yigongbao.module.basic.product.service.ProductService catalogProducts = mock();
    private final DesignQueryHelper access = mock();
    private final OrderMainEntity order = new OrderMainEntity();
    private final DesignPackageEntity pkg = new DesignPackageEntity();
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final com.yigongbao.module.order.mapper.OrderModificationApplyMapper modifications = mock();
    private final com.yigongbao.module.design.helper.PackageProductionQualifications qualifications =
            new com.yigongbao.module.design.helper.PackageProductionQualifications(mock(), packages, modifications);
    private final ProcessingApplicationServiceImpl service = new ProcessingApplicationServiceImpl(
            orders, batches, packages, packageFiles, apps, rows, oldProducts, oldFiles, access, cancellations, documents, json,
            new ProcessingModelFormats(mock(com.yigongbao.module.system.config.service.ConfigService.class)), qualifications, catalogProducts, mock());
    private MockedStatic<StpUtil> stp;
    private final SaSession session = mock();

    @BeforeAll static void metadata() {
        var assistant = new MapperBuilderAssistant(new Configuration(), "");
        for (var type : List.of(OrderMainEntity.class, DesignPackageEntity.class, DesignPackageBatchEntity.class,
                DesignPackageFileEntity.class, ProcessingApplicationEntity.class, ProcessingApplicationItemEntity.class,
                DesignProductEntity.class, DesignProductFileEntity.class)) TableInfoHelper.initTableInfo(assistant, type);
    }
    @BeforeEach void setup() {
        var product = new com.yigongbao.module.basic.product.vo.ProductVO();
        product.setId(71L); product.setCategory("17.1"); product.setCategoryName("模型"); product.setProductName("样件");
        var spec = new com.yigongbao.module.basic.product.vo.ProductSpecVO();
        spec.setId(72L); spec.setSpecName("标准"); product.setSpecs(List.of(spec));
        when(catalogProducts.listAllWithSpecs()).thenReturn(List.of(product));
        var model = new DesignPackageFileEntity();
        model.setId(7L); model.setFileName("a.stl"); model.setFileExt("stl");
        when(packageFiles.selectList(any())).thenReturn(List.of(model));
        stp = mockStatic(StpUtil.class);
        stp.when(StpUtil::getSession).thenReturn(session);
        when(session.get("permissions")).thenReturn(List.of(ProcessingApplicationServiceImpl.EDIT, ProcessingApplicationServiceImpl.VIEW));
        order.setId(1L); order.setOrderCode("ORD-001"); order.setPublicOrderCode("PUBLIC-001"); order.setStatus(2020); order.setOrderType(2); order.setDesignerId(8L);
        order.setExpectedDeliveryDate(LocalDateTime.of(2026, 12, 2, 16, 0));
        pkg.setId(2L); pkg.setOrderId(1L); pkg.setPackageCode("ORD-001-01"); pkg.setPackageSeq(1);
        when(orders.selectById(1L)).thenReturn(order);
        when(orders.selectByIdForUpdate(1L)).thenReturn(order);
        when(packages.selectOne(any())).thenReturn(pkg);
        when(packages.selectAssociatedType(1L, 2L)).thenReturn((Integer) null);
        when(access.getCurrentUserId()).thenReturn(8L);
    }
    @AfterEach void close() { stp.close(); }

    @Test void applicationFollowsPackageRouteWithinEitherOrderType() {
        order.setOrderType(1);
        when(packages.selectAssociatedType(1L, 2L)).thenReturn(2);
        assertTrue(service.get(1L, 2L, null).editable());
        assertDoesNotThrow(this::save);

        order.setOrderType(2);
        when(packages.selectAssociatedType(1L, 2L)).thenReturn(1);
        assertThrows(BusinessException.class, () -> service.get(1L, 2L, null));
        assertThrows(BusinessException.class, this::save);
        assertThrows(BusinessException.class, () -> service.document(1L, 2L, null, 1));
        assertThrows(BusinessException.class, () -> service.download(1L, 2L, 1L, null));
    }

    @Test void firstOpenSuggestsOnlyExplicitLegacyLinksAndDoesNotSave() {
        var file = new DesignPackageFileEntity();
        file.setId(7L); file.setFileExt("stl"); file.setFileName("a.stl");
        when(packageFiles.selectList(any())).thenReturn(List.of(file));
        var product = new DesignProductEntity();
        product.setId(10L); product.setQuantity(3); product.setMaterialName("光敏树脂");
        when(oldProducts.selectList(any())).thenReturn(List.of(product));
        var link = new DesignProductFileEntity();
        link.setDesignProductId(10L); link.setPackageFileId(7L);
        var wrong = new DesignProductFileEntity();
        wrong.setDesignProductId(10L); wrong.setPackageFileId(9L);
        when(oldFiles.selectList(any())).thenReturn(List.of(link, wrong));
        var result = service.get(1L, 2L, null);
        assertEquals(0, result.revision());
        assertEquals(1, result.items().size());
        assertEquals(7L, result.items().getFirst().packageFileId());
        assertEquals(3, result.items().getFirst().quantity());
        assertNull(result.items().getFirst().materialCode());
        verify(apps, never()).insert(any(ProcessingApplicationEntity.class));
    }

    @Test void approvedPrintCancellationKeepsTheNonMedicalArchiveReadableAndImmutable() throws Exception {
        order.setNeedsPhysicalDelivery(0);
        order.setStatus(2030);
        var app = new ProcessingApplicationEntity();
        app.setOrderId(1L);
        app.setPackageId(2L);
        app.setId(4L);
        app.setRevision(2);
        app.setStatus("ARCHIVED");
        when(apps.selectOne(any())).thenReturn(app);
        when(packages.selectAssociatedType(1L, 2L)).thenReturn(2);
        assertThrows(BusinessException.class, () -> service.history(1L, 2L, null));
        when(modifications.isProtectedPrintPackage(1L, 2L)).thenReturn(true);
        assertDoesNotThrow(() -> service.history(1L, 2L, null));
        verify(documents).history(order, app);
        assertThrows(BusinessException.class, this::save);
        assertThrows(BusinessException.class, () -> service.confirm(1L, 2L, null, 5L, 2));
        verify(documents, never()).ensure(any(), any(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {2030, 8010})
    void protectedLegacyPrintProductsRemainReadableWithoutAnApplicationOrDocument(int status) {
        order.setNeedsPhysicalDelivery(0);
        order.setStatus(status);
        when(modifications.isProtectedPrintPackage(1L, 2L)).thenReturn(true);
        when(packages.selectHistoricalAssociations(List.of(2L))).thenReturn(List.of(new DesignPackageMapper.Association(2L, 2)));
        when(session.get("permissions")).thenReturn(List.of(ProcessingApplicationServiceImpl.VIEW));
        var product = new DesignProductEntity();
        product.setId(71L);
        product.setProductName("原产品");
        product.setSpecName("原规格");
        product.setQuantity(3);
        var link = new DesignProductFileEntity();
        link.setDesignProductId(71L);
        link.setPackageFileId(7L);
        link.setPackageFileName("原模型.stl");
        when(oldProducts.selectList(any())).thenReturn(List.of(product));
        when(oldFiles.selectList(any())).thenReturn(List.of(link));
        var result = service.get(1L, 2L, null);
        assertNull(result.id());
        assertFalse(result.editable());
        assertNull(result.document());
        assertNull(result.header());
        var snapshot = result.historicalProducts().getFirst();
        assertEquals("原产品", snapshot.productName());
        assertEquals("原规格", snapshot.specName());
        assertEquals(3, snapshot.quantity());
        assertEquals(List.of("原模型.stl"), snapshot.modelNames());
        assertTrue(service.history(1L, 2L, null).isEmpty());
        assertThrows(BusinessException.class, () -> service.document(1L, 2L, null, 0));
        verify(access, atLeastOnce()).checkOrderReadable(1L);
        verifyNoInteractions(documents, catalogProducts);
        when(session.get("permissions")).thenReturn(List.of(ProcessingApplicationServiceImpl.EDIT));
        assertThrows(BusinessException.class, () -> service.get(1L, 2L, null));
        when(session.get("permissions")).thenReturn(List.of(ProcessingApplicationServiceImpl.VIEW));
        when(packages.selectHistoricalAssociations(List.of(2L))).thenReturn(List.of(new DesignPackageMapper.Association(2L, 1)));
        assertThrows(BusinessException.class, () -> service.get(1L, 2L, null));
    }
    @Test void orderDefaultsAndAnEmptyLineCannotClaimThePackage() {
        order.setPostalAddress("订单地址");
        var blank = new ProcessingApplicationSaveDTO.Item(null, null, null, 1, " ");
        var dto = new ProcessingApplicationSaveDTO(0, order.getExpectedDeliveryDate(), " ", "订单地址", List.of(blank));
        assertTrue(assertThrows(BusinessException.class, () -> service.save(1L, 2L, null, dto))
                .getMessage().contains("生产模型"));
        verify(apps, never()).insert(any(ProcessingApplicationEntity.class));
    }

    @Test void rejectsIncompleteDetailsBeforeSaving() {
        assertThrows(BusinessException.class, () -> service.save(1L, 2L, null,
                new ProcessingApplicationSaveDTO(0, null, "表面抛光", null, List.of())));
        verifyNoInteractionsWithWrites();
        verifyNoInteractions(documents);
    }
    @Test void savesAndRendersWithDeliveryFromOrder() {
        order.setOrderCode("ORD-001");
        order.setHospitalId(9L);
        order.setAreaId(12L);
        order.setAreaName("天河区");
        order.setIsUrgent(1);
        when(apps.hospitalProvince(9L, 12L)).thenReturn("广东省");
        order.setPublicOrderCode("PUBLIC-001");
        order.setIsPostal(1);
        order.setPostalAddress("订单地址");
        var result = service.save(1L, 2L, null, new ProcessingApplicationSaveDTO(0,
                order.getExpectedDeliveryDate().minusDays(1), "抛光", "客户端旧地址", List.of(validLine())));
        assertEquals(1, result.revision());
        assertEquals(order.getExpectedDeliveryDate(), result.deliveryTime());
        assertEquals("订单地址", result.postalAddress());
        verify(documents).ensure(any(), eq("PUBLIC-001-01"), argThat(snapshot ->
                "PUBLIC-001".equals(snapshot.header().orderCode()) && "广东省".equals(snapshot.header().areaName())
                        && Integer.valueOf(1).equals(snapshot.header().isUrgent()) && order.getExpectedDeliveryDate().equals(snapshot.deliveryTime())
                        && "订单地址".equals(snapshot.postalAddress()) && snapshot.items().size() == 1));
    }

    @Test void legacyNumberChangesNeitherHeaderConfirmationNorRevision() throws Exception {
        var header = service.get(1L, 2L, null).header();
        var app = new ProcessingApplicationEntity();
        app.setId(4L);
        app.setRevision(1);
        app.setStatus("DRAFT");
        app.setDeliveryTime(order.getExpectedDeliveryDate());
        app.setHeaderSnapshot(json.writeValueAsString(header).replace("PUBLIC-001", "ORD-001"));
        when(apps.selectOne(any())).thenReturn(app);
        var shown = service.get(1L, 2L, null);
        assertEquals("PUBLIC-001", shown.header().orderCode());
        assertFalse(shown.headerNeedsConfirmation());
        savedRow();
        var line = new ProcessingApplicationSaveDTO.Item(9L, 7L, "PROCESS_RESIN", 1, null,
                "group", "17.1", 71L, 72L, "PROCESS_WHITE");
        var oldHeader = json.readValue(app.getHeaderSnapshot(), com.yigongbao.module.design.vo.ProcessingApplicationVO.Header.class);
        assertEquals(1, service.save(1L, 2L, null, new ProcessingApplicationSaveDTO(1,
                order.getExpectedDeliveryDate(), null, null, List.of(line), oldHeader)).revision());
        app.setStatus("ARCHIVED");
        assertEquals("PUBLIC-001", service.get(1L, 2L, null).header().orderCode());
        assertTrue(app.getHeaderSnapshot().contains("ORD-001"));
        assertEquals(1, app.getRevision());
        verifyNoInteractionsWithWrites();
        app.setHeaderSnapshot(app.getHeaderSnapshot().replace("ORD-001", "OTHER"));
        assertThrows(BusinessException.class, () -> service.get(1L, 2L, null));
    }
    @Test void correctedOrderHeaderRequiresDesignerConfirmationBeforeIssuing() throws Exception {
        order.setPatientName("原患者");
        var previous = service.get(1L, 2L, null).header();
        var app = new ProcessingApplicationEntity();
        app.setId(4L); app.setRevision(1); app.setStatus("DRAFT");
        app.setHeaderSnapshot(json.writeValueAsString(previous));
        when(apps.selectOne(any())).thenReturn(app);
        order.setPatientName("更正患者");
        assertEquals("更正患者", service.get(1L, 2L, null).header().productName());
        assertTrue(assertThrows(BusinessException.class,
                () -> service.document(1L, 2L, null, 1)).getMessage().contains("表头已变化"));
        assertThrows(BusinessException.class, () -> service.archiveForCompletion(order, pkg));
        verify(documents, never()).ensure(any(), any(), any());
        assertThrows(BusinessException.class, () -> service.save(1L, 2L, null,
                new ProcessingApplicationSaveDTO(1, null, null, null, List.of())));
        var shown = service.get(1L, 2L, null);
        assertTrue(shown.headerNeedsConfirmation());
        assertNull(shown.document());
        order.setHospitalName("更正医院");
        assertThrows(BusinessException.class, () -> service.save(1L, 2L, null,
                new ProcessingApplicationSaveDTO(1, null, null, null, List.of(), shown.header())));
        when(apps.update(any(), any())).thenReturn(1);
        var confirmed = service.save(1L, 2L, null, new ProcessingApplicationSaveDTO(1, null, null, null,
                List.of(validLine()), service.get(1L, 2L, null).header()));
        assertEquals(2, confirmed.revision());
        assertFalse(confirmed.headerNeedsConfirmation());
        app.setStatus("ARCHIVED");
        order.setPatientName("再次修改");
        assertEquals("更正患者", service.get(1L, 2L, null).header().productName());
    }
    @Test void deniesOutsiderCancelledAndArchivedWrites() {
        when(access.getCurrentUserId()).thenReturn(99L);
        assertThrows(BusinessException.class, this::save);
        when(access.getCurrentUserId()).thenReturn(8L);
        when(cancellations.hasPendingCancelApply(1L)).thenReturn(true);
        assertThrows(BusinessException.class, this::save);
        when(cancellations.hasPendingCancelApply(1L)).thenReturn(false);
        var app = new ProcessingApplicationEntity();
        app.setStatus("ARCHIVED");
        when(apps.selectOne(any())).thenReturn(app);
        assertThrows(BusinessException.class, this::save);
    }
    @Test void revisionRequiresViewPermissionCurrentRevisionAndOpenDraft() {
        var app = new ProcessingApplicationEntity();
        app.setId(4L); app.setRevision(2); app.setStatus("DRAFT");
        when(apps.selectOne(any())).thenReturn(app);
        assertThrows(BusinessException.class, () -> service.revise(1L, 2L, null, 1, null));
        app.setStatus("ARCHIVED");
        assertThrows(BusinessException.class, () -> service.revise(1L, 2L, null, 2, null));
        when(session.get("permissions")).thenReturn(List.of(ProcessingApplicationServiceImpl.EDIT));
        assertThrows(BusinessException.class, () -> service.history(1L, 2L, null));
        assertThrows(BusinessException.class, () -> service.revise(1L, 2L, null, 2, null));
        verifyNoInteractions(documents);
        verifyNoInteractionsWithWrites();
    }

    @Test void rejectsWrongBatchForeignPackageFileAndMaterial() {
        assertThrows(BusinessException.class, () -> service.get(1L, 2L, 999L));
        assertThrows(BusinessException.class, () -> service.save(1L, 2L, null, dto(
                new ProcessingApplicationSaveDTO.Item(null, 888L, null, null, null))));
        assertThrows(BusinessException.class, () -> service.save(1L, 2L, null, dto(
                new ProcessingApplicationSaveDTO.Item(null, null, "NOT_A_MATERIAL", null, null))));
        assertThrows(BusinessException.class, () -> service.save(1L, 2L, null, dto(
                new ProcessingApplicationSaveDTO.Item(777L, null, null, null, null))));
        verify(apps, never()).insert(any(ProcessingApplicationEntity.class));
    }
    @Test void staleDifferentDraftConflictsButIdenticalRetryKeepsRevision() throws Exception {
        var app = new ProcessingApplicationEntity();
        app.setId(4L); app.setRevision(1); app.setStatus("DRAFT");
        var header = service.get(1L, 2L, null).header();
        app.setHeaderSnapshot(json.writeValueAsString(header));
        when(apps.selectOne(any())).thenReturn(app);
        app.setDeliveryTime(order.getExpectedDeliveryDate());
        savedRow();
        var retried = service.save(1L, 2L, null, new ProcessingApplicationSaveDTO(0,null,null,null,List.of(validLine())));
        assertEquals(1, retried.revision());
        assertThrows(BusinessException.class, () -> service.save(1L, 2L, null,
                new ProcessingApplicationSaveDTO(0,null,"变更",null,List.of(validLine()))));
        assertThrows(BusinessException.class, () -> service.document(1L, 2L, null, 0));
        verifyNoInteractionsWithWrites();
    }
    @Test void editorCanOpenWithoutViewButCannotExposeExistingFile() {
        when(session.get("permissions")).thenReturn(List.of(ProcessingApplicationServiceImpl.EDIT));
        assertTrue(service.get(1L, 2L, null).editable());
        verifyNoInteractions(documents);
        when(access.getCurrentUserId()).thenReturn(99L);
        assertThrows(BusinessException.class, () -> service.get(1L, 2L, null));
        when(access.getCurrentUserId()).thenReturn(8L);
        when(apps.packageIssued(2L)).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.get(1L, 2L, null));
        when(session.get("permissions")).thenReturn(List.of());
        assertThrows(BusinessException.class, () -> service.get(1L, 2L, null));
    }
    private void verifyNoInteractionsWithWrites() {
        verify(apps, never()).insert(any(ProcessingApplicationEntity.class));
        verify(apps, never()).update(any(), any());
    }
    @Test void refusesFractionalProductionQuantityInsteadOfTruncating() {
        String jsonText = "{\"expectedRevision\":0,\"items\":[{\"quantity\":1.5}]}";
        assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class,
                () -> json.readValue(jsonText, ProcessingApplicationSaveDTO.class));
    }
    @Test void cannotRenderNewDraftDocumentForCancelledOrder() {
        order.setStatus(9010);
        var app = new ProcessingApplicationEntity();
        app.setId(4L); app.setRevision(1); app.setStatus("DRAFT");
        when(apps.selectOne(any())).thenReturn(app);
        var failure = assertThrows(BusinessException.class, () -> service.document(1L,2L,null,1));
        assertTrue(failure.getMessage().contains("状态"));
        verify(documents, never()).ensure(any(),any(),any());
    }
    @Test void issuedOriginalCannotAcquireANewDraftWhenOrderReturnsToDesign() {
        when(apps.packageIssued(2L)).thenReturn(true);
        assertFalse(service.get(1L, 2L, null).editable());
        assertThrows(BusinessException.class, this::save);
    }
    private ProcessingApplicationSaveDTO.Item validLine() {
        return new ProcessingApplicationSaveDTO.Item(null, 7L, "PROCESS_RESIN", 1, null, "group", "17.1", 71L, 72L, "PROCESS_WHITE");
    }

    private void savedRow() {
        var row = new ProcessingApplicationItemEntity();
        row.setId(9L); row.setPackageFileId(7L); row.setFileName("a.stl");
        row.setGroupKey("group"); row.setProductCategory("17.1"); row.setProductId(71L);
        row.setMaterialCode("PROCESS_RESIN"); row.setMaterialName("树脂"); row.setQuantity(1);
        row.setColorCode("PROCESS_WHITE"); row.setColorName("白色");
        when(rows.selectList(any())).thenReturn(List.of(row));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void changedDeliveryCreatesNewVersionAtPreviewOrHandoff(boolean preview) throws Exception {
        var app = new ProcessingApplicationEntity();
        app.setId(4L); app.setOrderId(1L); app.setRevision(1); app.setStatus("DRAFT");
        app.setDeliveryTime(order.getExpectedDeliveryDate());
        when(packages.selectAssociatedType(1L, 2L)).thenReturn(2);
        app.setPostalAddress("A");
        app.setHeaderSnapshot(json.writeValueAsString(service.get(1L, 2L, null).header()));
        order.setPostalAddress("B");
        order.setExpectedDeliveryDate(order.getExpectedDeliveryDate().plusDays(1));
        when(apps.selectOne(any())).thenReturn(app);
        savedRow();
        when(apps.update(any(), any())).thenReturn(1);
        var old = new ProcessingApplicationDocumentEntity();
        old.setRevision(1); old.setId(41L);
        when(documents.current(app)).thenReturn(old);
        assertNull(service.get(1L, 2L, null).document());
        verify(documents, never()).view(order, old);
        var generated = new ProcessingApplicationDocumentEntity();
        generated.setId(42L); generated.setRevision(2);
        when(documents.ensure(eq(app), eq("PUBLIC-001-01"), any())).thenAnswer(call -> {
            assertEquals(2, app.getRevision());
            var snapshot = call.getArgument(2, com.yigongbao.module.design.helper.ProcessingApplicationSnapshot.class);
            assertEquals("B", snapshot.postalAddress());
            assertEquals(order.getExpectedDeliveryDate(), snapshot.deliveryTime());
            return generated;
        });
        if (!preview) {
            assertThrows(BusinessException.class, () -> service.archiveForCompletion(order, pkg));
            verify(documents, never()).ensure(any(), any(), any());
            return;
        }
        service.document(1L, 2L, null, 1);
        verify(documents).ensure(eq(app), eq("PUBLIC-001-01"), any());
        assertEquals("B", app.getPostalAddress());
        assertEquals(order.getExpectedDeliveryDate(), app.getDeliveryTime());
    }

    @Test void onlyConfirmedCurrentDocumentCanBeArchived() throws Exception {
        var app = new ProcessingApplicationEntity();
        app.setId(4L); app.setOrderId(1L); app.setRevision(2); app.setStatus("DRAFT");
        app.setDeliveryTime(order.getExpectedDeliveryDate());
        when(packages.selectAssociatedType(1L, 2L)).thenReturn(2);
        app.setHeaderSnapshot(json.writeValueAsString(service.get(1L, 2L, null).header()));
        when(apps.selectOne(any())).thenReturn(app);
        savedRow();
        var current = new ProcessingApplicationDocumentEntity();
        current.setId(42L); current.setRevision(2);
        when(documents.current(app)).thenReturn(current);
        assertThrows(BusinessException.class, () -> service.archiveForCompletion(order, pkg));
        assertThrows(BusinessException.class, () -> service.confirm(1L, 2L, null, 41L, 2));
        assertThrows(BusinessException.class, () -> service.confirm(1L, 2L, null, 42L, 1));
        service.confirm(1L, 2L, null, 42L, 2);
        verify(documents).confirm(order, current);
        current.setConfirmedAt(LocalDateTime.now());
        when(apps.update(any(), any())).thenReturn(1);
        service.archiveForCompletion(order, pkg);
        verify(apps).update(any(), any());
    }

    private void save() {
        service.save(1L, 2L, null, dto(validLine()));
    }
    private ProcessingApplicationSaveDTO dto(ProcessingApplicationSaveDTO.Item... items) {
        return new ProcessingApplicationSaveDTO(0,null,null,null,List.of(items));
    }
}
