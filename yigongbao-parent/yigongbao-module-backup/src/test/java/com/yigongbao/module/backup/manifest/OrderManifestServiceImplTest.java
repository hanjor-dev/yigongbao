package com.yigongbao.module.backup.manifest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.OrderAssetResolution;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import com.yigongbao.module.backup.manifest.model.RelationGap;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.receipt.mapper.OrderBackupReceiptMapper;
import com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptEntity;
import com.yigongbao.module.order.service.OrderMainService;
import com.yigongbao.module.order.vo.order.OrderListVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.LinkedHashMap;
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
        when(resolver.resolve(order)).thenReturn(List.of(asset("201", "101", "10.1")));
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
        ManifestAsset asset = asset("201", "101", "10.1");
        when(resolver.resolve(order)).thenReturn(List.of(asset, asset));
        var service = new OrderManifestServiceImpl(orderService, List.of(resolver), new ObjectMapper());

        OrderManifest first = service.createManifest(7L);
        OrderManifest second = service.createManifest(7L);

        assertThat(first.assets()).hasSize(1);
        assertThat(first.canonicalJson()).isEqualTo(second.canonicalJson());
        assertThat(first.identityDigest()).isEqualTo(second.identityDigest());
        assertThat(first.order()).containsKeys("id", "status", "createTime");
        assertThat(first.assets().get(0).relations()).hasSize(1);
        assertThat(first.schemaVersion()).isEqualTo(2);
        assertThat(first.backupCompleteness().name()).isEqualTo("COMPLETE");
        assertThat(first.relationGaps()).isEmpty();
        assertThat(first.relationshipStateHash()).matches("[0-9a-f]{64}");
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
        when(resolver.resolve(order)).thenReturn(List.of(asset("201", "101", "10.1")));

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
        ManifestAsset first = asset("201", "101", "10.1");
        ManifestAsset second = asset("201", "102", "10.2");
        when(resolver.resolve(order)).thenReturn(List.of(first, second));

        var manifest = new OrderManifestServiceImpl(orderService, List.of(resolver), new ObjectMapper())
                .createManifest(7L);

        assertThat(manifest.assets()).hasSize(1);
        assertThat(manifest.assets().getFirst().relations()).hasSize(2);
    }

    @Test
    void resolverFailureFailsWholeOrder() {
        OrderMainEntity order = formalOrder();
        IllegalStateException resolverFailure = new IllegalStateException("unreadable relation");
        when(orderService.getById(7L)).thenReturn(order);
        when(resolver.assetType()).thenReturn("drawing");
        when(resolver.resolve(order)).thenThrow(resolverFailure);
        var service = new OrderManifestServiceImpl(orderService, List.of(resolver), new ObjectMapper());

        assertThatThrownBy(() -> service.createManifest(7L))
                .isSameAs(resolverFailure);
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

    @Test
    void degradedManifestIncludesRealAssetsAndStructuredGaps() {
        OrderMainEntity order = formalOrder();
        when(orderService.getById(7L)).thenReturn(order);
        when(resolver.resolveWithGaps(order)).thenReturn(new OrderAssetResolution(
                List.of(asset("201", "101", "10.2")), List.of(gap("100", "200"))));

        OrderManifest manifest = new OrderManifestServiceImpl(orderService, List.of(resolver),
                new ObjectMapper(), mock(OrderBackupReceiptMapper.class)).createDegradedManifest(7L);

        assertThat(manifest.schemaVersion()).isEqualTo(2);
        assertThat(manifest.backupCompleteness().name()).isEqualTo("INCOMPLETE");
        assertThat(manifest.assets()).extracting(ManifestAsset::assetId).containsExactly("201");
        assertThat(manifest.relationGaps()).singleElement()
                .extracting(RelationGap::reasonCode).isEqualTo("FILE_RECORD_NOT_FOUND");
        assertThat(manifest.relationGapCount()).isEqualTo(1);
        assertThat(manifest.relationshipStateHash()).matches("[0-9a-f]{64}");
    }

    @Test
    void degradedManifestAllowsZeroAssetsButRejectsAStateWithoutAnyGap() {
        OrderMainEntity order = formalOrder();
        when(orderService.getById(7L)).thenReturn(order);
        when(resolver.resolveWithGaps(order)).thenReturn(
                new OrderAssetResolution(List.of(), List.of(gap("100", "200"))),
                new OrderAssetResolution(List.of(asset("200", "100", "10.1")), List.of()));
        OrderManifestServiceImpl service = new OrderManifestServiceImpl(orderService, List.of(resolver),
                new ObjectMapper(), mock(OrderBackupReceiptMapper.class));

        assertThat(service.createDegradedManifest(7L).assets()).isEmpty();
        assertThatThrownBy(() -> service.createDegradedManifest(7L))
                .isInstanceOf(ManifestResolutionException.class)
                .extracting(error -> ((ManifestResolutionException) error).errorCode())
                .isEqualTo(BackupErrorCode.RELATION_GAPS_RESOLVED);
    }

    @Test
    void terminalReceiptPreventsCreatingAnotherDegradedManifest() {
        OrderBackupReceiptMapper receiptMapper = mock(OrderBackupReceiptMapper.class);
        OrderBackupReceiptEntity terminal = new OrderBackupReceiptEntity();
        terminal.setReceiptStatus("ACTIVE");
        when(receiptMapper.selectCurrentActive(7L)).thenReturn(terminal);
        OrderManifestServiceImpl service = new OrderManifestServiceImpl(orderService, List.of(resolver),
                new ObjectMapper(), receiptMapper);

        assertThatThrownBy(() -> service.createDegradedManifest(7L))
                .isInstanceOf(ManifestResolutionException.class)
                .extracting(error -> ((ManifestResolutionException) error).errorCode())
                .isEqualTo(BackupErrorCode.STATE_CONFLICT);
        verifyNoInteractions(resolver);
    }

    @Test
    void degradedConfirmationAcceptsSameStateAndRejectsEveryRelationshipDrift() {
        OrderMainEntity order = formalOrder();
        when(orderService.getById(7L)).thenReturn(order);
        OrderAssetResolution baseline = new OrderAssetResolution(
                List.of(asset("201", "101", "10.2")), List.of(gap("100", "200")));
        when(resolver.resolveWithGaps(order)).thenReturn(baseline);
        OrderManifestServiceImpl service = new OrderManifestServiceImpl(orderService, List.of(resolver),
                new ObjectMapper(), mock(OrderBackupReceiptMapper.class));
        OrderManifest manifest = service.createDegradedManifest(7L);

        assertThat(service.confirmDegradedManifest(7L, manifest.revision(), manifest.relationshipStateHash())
                .identityDigest()).isEqualTo(manifest.relationshipStateHash());

        List<OrderAssetResolution> changedStates = List.of(
                new OrderAssetResolution(List.of(asset("201", "101", "10.2"), asset("200", "100", "10.1")), List.of()),
                new OrderAssetResolution(List.of(asset("201", "101", "10.2")),
                        List.of(gap("100", "200"), gap("102", "202"))),
                new OrderAssetResolution(List.of(asset("202", "101", "10.2")), List.of(gap("100", "200"))),
                new OrderAssetResolution(List.of(asset("201", "103", "10.2")), List.of(gap("100", "200")))
        );
        for (OrderAssetResolution changed : changedStates) {
            when(resolver.resolveWithGaps(order)).thenReturn(changed);
            assertThatThrownBy(() -> service.confirmDegradedManifest(
                    7L, manifest.revision(), manifest.relationshipStateHash()))
                    .isInstanceOf(ManifestResolutionException.class)
                    .extracting(error -> ((ManifestResolutionException) error).errorCode())
                    .isEqualTo(BackupErrorCode.MANIFEST_CHANGED);
        }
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

    private static ManifestAsset asset(String fileId, String sourceRecordId, String value) {
        String owner = RelationshipStateHasher.relationOwnerKey("ORDER_FILE", sourceRecordId);
        String relationHash = RelationshipStateHasher.relationHash(
                "ORDER_FILE", sourceRecordId, value, fileId);
        Map<String, Object> relation = new LinkedHashMap<>();
        relation.put("relationKind", "ORDER_FILE");
        relation.put("sourceRecordId", sourceRecordId);
        relation.put("relationOwnerKey", owner);
        relation.put("relationValue", value);
        relation.put("originalFileId", fileId);
        relation.put("relationVersion", "0");
        relation.put("relationHash", relationHash);
        return new ManifestAsset(fileId, "file", "orders/7/" + fileId + ".bin",
                fileId + ".bin", "a".repeat(64), 3, List.of(relation));
    }

    private static RelationGap gap(String sourceRecordId, String fileId) {
        String owner = RelationshipStateHasher.relationOwnerKey("ORDER_FILE", sourceRecordId);
        return new RelationGap("ORDER_FILE", sourceRecordId, owner, "10.1", fileId,
                "FILE_RECORD_NOT_FOUND", "订单文件不存在: " + fileId,
                RelationshipStateHasher.relationHash("ORDER_FILE", sourceRecordId, "10.1", fileId));
    }
}
