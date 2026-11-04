package com.yigongbao.module.backup.manifest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import com.yigongbao.module.order.service.OrderMainService;
import com.yigongbao.module.order.vo.order.OrderListVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class OrderManifestServiceImplTest {
    @Test
    void logsReadableManifestStagesAndAssetSummary() {
        OrderMainEntity order = formalOrder();
        when(orderService.getById(7L)).thenReturn(order);
        when(resolver.assetType()).thenReturn("工程文件");
        when(resolver.resolve(order)).thenReturn(List.of(
                new ManifestAsset("f-1", "drawing", "orders/7/a.bin", "abc", 3, Map.of())));
        Logger logger = (Logger) LoggerFactory.getLogger(OrderManifestServiceImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start(); logger.addAppender(appender);
        try {
            new OrderManifestServiceImpl(orderService, List.of(resolver), new ObjectMapper()).createManifest(7L);
        } finally { logger.detachAppender(appender); }

        String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .collect(java.util.stream.Collectors.joining("\n"));
        assertThat(logs).contains("订单备份清单生成开始", "订单ID=7", "资产解析完成", "资产类型=工程文件",
                "文件数量=1", "文件容量=3 字节", "订单备份清单生成完成");
    }

    private final OrderMainService orderService = mock(OrderMainService.class);
    private final ManifestAssetResolver resolver = mock(ManifestAssetResolver.class);

    @BeforeEach
    void defaultDisplaySnapshot() {
        when(orderService.buildOrderListSnapshot(any())).thenAnswer(invocation -> {
            OrderMainEntity source = invocation.getArgument(0);
            OrderListVO display = new OrderListVO();
            display.setId(source.getId());
            display.setOrderCode(source.getOrderCode());
            display.setStatus(source.getStatus());
            display.setCreateTime(source.getCreateTime());
            return display;
        });
    }

    @Test
    void createsDeterministicFullSnapshotAndDeduplicatesAssets() {
        OrderMainEntity order = formalOrder();
        when(orderService.getById(7L)).thenReturn(order);
        when(resolver.assetType()).thenReturn("attachment");
        ManifestAsset asset = new ManifestAsset("f-1", "attachment", "orders/7/a.bin", "abc", 3,
                Map.of("relationId", 11L));
        when(resolver.resolve(order)).thenReturn(List.of(asset, asset));
        var service = new OrderManifestServiceImpl(orderService, List.of(resolver), new ObjectMapper());

        OrderManifest first = service.createManifest(7L);
        OrderManifest second = service.createManifest(7L);

        assertThat(first.assets()).hasSize(1);
        assertThat(first.canonicalJson()).isEqualTo(second.canonicalJson());
        assertThat(first.identityDigest()).isEqualTo(second.identityDigest());
        assertThat(first.order()).containsKeys("id", "status", "createTime");
        assertThat(first.assets().get(0).relations()).hasSize(1);
    }

    @Test
    void includesRawOrderAndCompleteOrderListDisplaySnapshot() {
        OrderMainEntity order = formalOrder();
        OrderListVO display = new OrderListVO();
        display.setId(7L);
        display.setOrderCode("ORD-7");
        display.setHospitalName("第一医院");
        display.setStatusName("设计中");
        display.setRebuildProjectList(List.of());
        when(orderService.getById(7L)).thenReturn(order);
        when(orderService.buildOrderListSnapshot(order)).thenReturn(display);
        when(resolver.resolve(order)).thenReturn(List.of(
                new ManifestAsset("f-1", "attachment", "orders/7/a.bin", "abc", 3, Map.of())));

        OrderManifest manifest = new OrderManifestServiceImpl(
                orderService, List.of(resolver), new ObjectMapper()).createManifest(7L);

        assertThat(manifest.order()).containsEntry("orderCode", "ORD-7");
        assertThat(manifest.orderDisplay())
                .containsEntry("hospitalName", "第一医院")
                .containsEntry("statusName", "设计中")
                .containsKey("rebuildProjectList");
        verify(orderService).buildOrderListSnapshot(order);
    }

    @Test
    void refusesToCreateManifestWhenNoAssetResolverIsRegistered() {
        when(orderService.getById(7L)).thenReturn(formalOrder());
        var service = new OrderManifestServiceImpl(orderService, List.of(), new ObjectMapper());

        assertThatThrownBy(() -> service.createManifest(7L))
                .isInstanceOf(ManifestResolutionException.class)
                .hasMessageContaining("解析器");
    }

    @Test
    void preservesDistinctBusinessRelationsWhenObjectIsDeduplicated() {
        OrderMainEntity order = formalOrder();
        when(orderService.getById(7L)).thenReturn(order);
        when(resolver.assetType()).thenReturn("attachment");
        ManifestAsset first = new ManifestAsset("f-1", "attachment", "orders/7/a.bin", "abc", 3,
                Map.of("relationId", 11L));
        ManifestAsset second = new ManifestAsset("f-1", "attachment", "orders/7/a.bin", "abc", 3,
                Map.of("relationId", 12L));
        when(resolver.resolve(order)).thenReturn(List.of(first, second));

        var manifest = new OrderManifestServiceImpl(orderService, List.of(resolver), new ObjectMapper())
                .createManifest(7L);

        assertThat(manifest.assets()).hasSize(1);
        assertThat(manifest.assets().getFirst().relations()).hasSize(2);
    }

    @Test
    void resolverFailureFailsWholeOrder() {
        OrderMainEntity order = formalOrder();
        when(orderService.getById(7L)).thenReturn(order);
        when(resolver.assetType()).thenReturn("drawing");
        when(resolver.resolve(order)).thenThrow(new IllegalStateException("unreadable relation"));
        var service = new OrderManifestServiceImpl(orderService, List.of(resolver), new ObjectMapper());

        assertThatThrownBy(() -> service.createManifest(7L))
                .isInstanceOf(ManifestResolutionException.class)
                .hasMessageContaining("drawing");
    }

    @Test
    void draftOrderCannotBeManifested() {
        OrderMainEntity order = formalOrder();
        order.setStatus(com.yigongbao.flow.enums.FlowStatusEnum.DRAFT.getValue());
        when(orderService.getById(7L)).thenReturn(order);
        var service = new OrderManifestServiceImpl(orderService, List.of(), new ObjectMapper());

        assertThatThrownBy(() -> service.createManifest(7L))
                .isInstanceOf(ManifestResolutionException.class);
    }

    private static OrderMainEntity formalOrder() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setStatus(2030);
        order.setIsDeleted(0);
        order.setOrderCode("ORD-7");
        order.setCreateTime(java.time.LocalDateTime.of(2026, 1, 2, 3, 4));
        return order;
    }
}
