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
    private final DesignQueryHelper access = mock();
    private final OrderMainEntity order = new OrderMainEntity();
    private final DesignPackageEntity pkg = new DesignPackageEntity();
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final ProcessingApplicationServiceImpl service = new ProcessingApplicationServiceImpl(
            orders, batches, packages, packageFiles, apps, rows, oldProducts, oldFiles, access, cancellations, documents, json);
    private MockedStatic<StpUtil> stp;
    private final SaSession session = mock();

    @BeforeAll static void metadata() {
        var assistant = new MapperBuilderAssistant(new Configuration(), "");
        for (var type : List.of(OrderMainEntity.class, DesignPackageEntity.class, DesignPackageBatchEntity.class,
                DesignPackageFileEntity.class, ProcessingApplicationEntity.class, ProcessingApplicationItemEntity.class,
                DesignProductEntity.class, DesignProductFileEntity.class)) TableInfoHelper.initTableInfo(assistant, type);
    }
    @BeforeEach void setup() {
        stp = mockStatic(StpUtil.class);
        stp.when(StpUtil::getSession).thenReturn(session);
        when(session.get("permissions")).thenReturn(List.of(ProcessingApplicationServiceImpl.EDIT, ProcessingApplicationServiceImpl.VIEW));
        order.setId(1L); order.setStatus(2020); order.setOrderType(2); order.setDesignerId(8L);
        order.setExpectedDeliveryDate(LocalDateTime.of(2026, 12, 2, 16, 0));
        pkg.setId(2L); pkg.setOrderId(1L); pkg.setPackageCode("P01");
        when(orders.selectById(1L)).thenReturn(order);
        when(orders.selectByIdForUpdate(1L)).thenReturn(order);
        when(packages.selectOne(any())).thenReturn(pkg);
        when(access.getCurrentUserId()).thenReturn(8L);
    }
    @AfterEach void close() { stp.close(); }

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
    @Test void acceptsPartialDraftAndReturnsNewRevision() {
        var result = service.saveDraft(1L, 2L, null,
                new ProcessingApplicationSaveDTO(0, null, null, null, List.of()));
        assertEquals(1, result.revision());
        assertNull(result.deliveryTime());
        verify(apps).insert(any(ProcessingApplicationEntity.class));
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
    @Test void rejectsWrongBatchForeignPackageFileAndMaterial() {
        assertThrows(BusinessException.class, () -> service.get(1L, 2L, 999L));
        assertThrows(BusinessException.class, () -> service.saveDraft(1L, 2L, null, dto(
                new ProcessingApplicationSaveDTO.Item(null, 888L, null, null, null))));
        assertThrows(BusinessException.class, () -> service.saveDraft(1L, 2L, null, dto(
                new ProcessingApplicationSaveDTO.Item(null, null, "NOT_A_MATERIAL", null, null))));
        assertThrows(BusinessException.class, () -> service.saveDraft(1L, 2L, null, dto(
                new ProcessingApplicationSaveDTO.Item(777L, null, null, null, null))));
        verify(apps, never()).insert(any(ProcessingApplicationEntity.class));
    }
    @Test void staleDifferentDraftConflictsButIdenticalRetryKeepsRevision() throws Exception {
        var app = new ProcessingApplicationEntity();
        app.setId(4L); app.setRevision(1); app.setStatus("DRAFT");
        var header = service.get(1L, 2L, null).header();
        app.setHeaderSnapshot(json.writeValueAsString(header));
        when(apps.selectOne(any())).thenReturn(app);
        var retried = service.saveDraft(1L, 2L, null, new ProcessingApplicationSaveDTO(0,null,null,null,List.of()));
        assertEquals(1, retried.revision());
        assertThrows(BusinessException.class, () -> service.saveDraft(1L, 2L, null,
                new ProcessingApplicationSaveDTO(0,null,"变更",null,List.of())));
        assertThrows(BusinessException.class, () -> service.document(1L, 2L, null, 0));
        verifyNoInteractionsWithWrites();
    }
    @Test void editorCanOpenWithoutViewButCannotExposeExistingFile() {
        when(session.get("permissions")).thenReturn(List.of(ProcessingApplicationServiceImpl.EDIT));
        assertTrue(service.get(1L, 2L, null).editable());
        verifyNoInteractions(documents);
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
    private void save() { service.saveDraft(1L, 2L, null, dto()); }
    private ProcessingApplicationSaveDTO dto(ProcessingApplicationSaveDTO.Item... items) {
        return new ProcessingApplicationSaveDTO(0,null,null,null,List.of(items));
    }
}
