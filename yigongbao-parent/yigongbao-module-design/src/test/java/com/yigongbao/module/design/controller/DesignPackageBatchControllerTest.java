package com.yigongbao.module.design.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.design.entity.DesignPackageBatchEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.helper.DesignQueryHelper;
import com.yigongbao.module.design.helper.PackageProductionQualifications;
import com.yigongbao.module.design.service.DesignPackageBatchService;
import com.yigongbao.module.design.service.DesignPackageFileService;
import com.yigongbao.module.design.service.DesignPackageService;
import com.yigongbao.module.design.service.DesignProductService;
import com.yigongbao.module.design.service.impl.ProcessingPackageData;
import com.yigongbao.module.order.service.OrderMainService;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class DesignPackageBatchControllerTest {
    @Test
    void countsFrozenNonMedicalDraftsUsingTheirHistoricalPackageRoute() {
        var orders = mock(OrderMainService.class);
        var batches = mock(DesignPackageBatchService.class);
        var packages = mock(DesignPackageService.class);
        var files = mock(DesignPackageFileService.class);
        var processing = mock(ProcessingPackageData.class);
        var qualifications = mock(PackageProductionQualifications.class);
        var controller = new DesignPackageBatchController(orders, batches, packages, mock(DesignProductService.class),
                files, processing, mock(DesignQueryHelper.class), qualifications);
        var order = new OrderMainEntity();
        order.setId(11L);
        order.setNeedsPhysicalDelivery(0);
        var batch = new DesignPackageBatchEntity();
        batch.setId(22L);
        batch.setOrderId(11L);
        var pkg = new DesignPackageEntity();
        pkg.setId(33L);
        pkg.setOrderId(11L);
        pkg.setBatchId(22L);
        when(orders.getById(11L)).thenReturn(order);
        when(batches.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(batch));
        when(packages.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(pkg));
        when(qualifications.protectedPackages(List.of(order))).thenReturn(Set.of(33L));
        when(qualifications.associatedTypes(List.of(pkg))).thenReturn(Map.of(33L, 2));
        when(qualifications.associatedTypes(List.of(pkg), Set.of(33L))).thenReturn(Map.of(33L, 2));
        when(processing.summaries(order, List.of(pkg), Map.of(), false, Set.of(33L))).thenReturn(
                Map.of(33L, new ProcessingPackageData.Summary(1, null, false, Set.of(), null)));
        var result = controller.list(11L).getData().getFirst();
        assertEquals(1, result.getPackageCount());
        assertEquals(1, result.getCompletedPackageCount());
    }
}
