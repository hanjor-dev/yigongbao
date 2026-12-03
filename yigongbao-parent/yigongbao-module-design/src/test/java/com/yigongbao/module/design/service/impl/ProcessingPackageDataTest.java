package com.yigongbao.module.design.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.design.entity.*;
import com.yigongbao.module.design.mapper.*;
import com.yigongbao.module.design.service.DesignProductFileService;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcessingPackageDataTest {
    private final ProcessingApplicationMapper apps = mock();
    private final ProcessingApplicationDocumentMapper docs = mock();
    private final ProcessingApplicationItemMapper items = mock();
    private final FileService files = mock();
    private final DesignProductMapper products = mock();
    private final DesignProductFileService links = mock();
    private final ProcessingModelFormats formats = mock();
    private final ProcessingPackageData data = new ProcessingPackageData(apps, docs, items, files,
            mock(PlatformTransactionManager.class), products, links, formats, new ObjectMapper());

    @Test
    void issuedLegacyPackageRetainsProductProgressAlongsideUnissuedAndArchivedPackages() {
        var order = new OrderMainEntity();
        order.setId(1L);
        order.setOrderCode("ORD");
        order.setPublicOrderCode("PUBLIC");
        var issued = pkg(10L);
        var unissued = pkg(11L);
        var archived = pkg(12L);
        var app = new ProcessingApplicationEntity();
        app.setPackageId(12L);
        app.setId(22L);
        app.setStatus("ARCHIVED");
        app.setArchivedDocumentId(32L);
        var product = new DesignProductEntity();
        product.setPackageId(10L);
        product.setId(55L);
        var fileLink = new DesignProductFileEntity();
        fileLink.setDesignProductId(55L);
        fileLink.setPackageFileId(66L);
        when(apps.legacyIssuedPackages(1L, Set.of(10L, 11L, 12L))).thenReturn(List.of(10L));
        when(apps.selectList(any())).thenReturn(List.of(app));
        when(products.selectList(any())).thenReturn(List.of(product));
        when(links.listByProductIds(List.of(55L))).thenReturn(List.of(fileLink));

        var summaries = data.summaries(order, List.of(issued, unissued, archived), Map.of(), false);

        assertTrue(summaries.get(10L).complete());
        assertTrue(summaries.get(10L).locked());
        assertEquals(1, summaries.get(10L).count());
        assertEquals(Set.of(66L), summaries.get(10L).filledFiles());
        assertEquals("包 PUBLIC-11：请先填写并保存加工申请单", summaries.get(11L).issue());
        assertFalse(summaries.get(11L).locked());
        assertTrue(summaries.get(12L).complete());
        verifyNoInteractions(docs, files, formats);
    }

    @Test
    void activeDraftProgressUsesCurrentHeaderAndReportsPackageSpecificRequirements() {
        var order = new OrderMainEntity();
        order.setId(1L);
        order.setOrderCode("ORD");
        order.setPublicOrderCode("PUBLIC");
        order.setHospitalName("新医院");
        var stale = new ProcessingApplicationEntity();
        stale.setPackageId(4L);
        stale.setId(14L);
        stale.setStatus("DRAFT");
        stale.setHeaderSnapshot("{\"orderCode\":\"ORD\"}");
        var current = new ProcessingApplicationEntity();
        current.setPackageId(5L);
        current.setId(15L);
        current.setStatus("DRAFT");
        current.setHeaderSnapshot("{\"orderCode\":\"PUBLIC\",\"hospitalName\":\"新医院\"}");
        when(apps.selectList(any())).thenReturn(List.of(stale, current));

        var summaries = data.summaries(order, List.of(pkg(4L), pkg(5L)), Map.of(), false);

        assertTrue(summaries.get(4L).issue().contains("表头已变化"));
        assertEquals("包 PUBLIC-5：请填写加工明细", summaries.get(5L).issue());
        verify(formats).auxiliaryExtensions();
        verify(apps).selectList(any());
        verify(items).selectList(any());
    }

    @Test
    void validDraftCanBeDisplayedBeforeConfirmationAndStaleDeliveryHidesIt() {
        var order = new OrderMainEntity();
        order.setId(1L);
        order.setOrderCode("ORD");
        order.setPublicOrderCode("PUBLIC");
        order.setExpectedDeliveryDate(java.time.LocalDateTime.of(2026, 11, 30, 14, 0));
        var app = new ProcessingApplicationEntity();
        app.setPackageId(4L);
        app.setId(14L);
        app.setRevision(2);
        app.setStatus("DRAFT");
        app.setHeaderSnapshot("{\"orderCode\":\"ORD\"}");
        app.setDeliveryTime(order.getExpectedDeliveryDate());
        var model = new DesignPackageFileEntity();
        model.setId(44L);
        model.setFileExt("stl");
        var row = new ProcessingApplicationItemEntity();
        row.setApplicationId(14L);
        row.setPackageFileId(44L);
        row.setMaterialCode("WHITE_RESIN");
        row.setQuantity(1);
        var doc = new ProcessingApplicationDocumentEntity();
        doc.setId(33L);
        doc.setApplicationId(14L);
        doc.setFileId("xlsx-id");
        doc.setRevision(2);
        var file = new com.yigongbao.module.basic.file.vo.FileVO();
        file.setId("xlsx-id");
        file.setFileName("模型加工申请单.xlsx");
        when(apps.selectList(any())).thenReturn(List.of(app));
        when(items.selectList(any())).thenReturn(List.of(row));
        when(docs.selectCurrent(List.of(app))).thenReturn(List.of(doc));
        when(files.listByIds(List.of("xlsx-id"))).thenReturn(List.of(file));
        var packages = List.of(pkg(4L));
        var byPackage = Map.of(4L, List.of(model));

        var pending = data.summaries(order, packages, byPackage, true).get(4L);
        assertTrue(pending.filled());
        assertFalse(pending.complete());
        assertTrue(pending.issue().contains("请先确认"));
        assertEquals(33L, pending.document().documentId());
        assertFalse(pending.document().confirmed());

        doc.setConfirmedAt(java.time.LocalDateTime.now());
        var ready = data.summaries(order, packages, byPackage, true).get(4L);
        assertTrue(ready.complete());
        assertTrue(ready.document().confirmed());
        var hidden = data.summaries(order, packages, byPackage, false).get(4L);
        assertTrue(hidden.complete());
        assertNull(hidden.document());

        order.setExpectedDeliveryDate(order.getExpectedDeliveryDate().plusDays(1));
        var stale = data.summaries(order, packages, byPackage, true).get(4L);
        assertFalse(stale.complete());
        assertNull(stale.document());
        var historical = data.summaries(order, packages, byPackage, true, java.util.Set.of(4L)).get(4L);
        assertEquals(33L, historical.document().documentId());
        assertFalse(historical.locked());
    }

    private static DesignPackageEntity pkg(long id) {
        var pkg = new DesignPackageEntity();
        pkg.setId(id);
        pkg.setOrderId(1L);
        pkg.setPackageCode("ORD-" + id);
        return pkg;
    }
}
