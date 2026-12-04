package com.yigongbao.module.backup.manifest;

import com.yigongbao.module.design.mapper.ProcessingApplicationMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.OrderAssetResolution;
import com.yigongbao.module.basic.file.entity.FileDetail;
import com.yigongbao.module.basic.file.mapper.FileDetailMapper;
import com.yigongbao.module.design.entity.DesignDrawingEntity;
import com.yigongbao.module.design.entity.DesignInstructionEntity;
import com.yigongbao.module.design.entity.DesignModelEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignPackageFileEntity;
import com.yigongbao.module.design.entity.DesignPackageFileScreenshotEntity;
import com.yigongbao.module.design.mapper.DesignDrawingMapper;
import com.yigongbao.module.design.mapper.DesignInstructionMapper;
import com.yigongbao.module.design.mapper.DesignModelMapper;
import com.yigongbao.module.design.mapper.DesignPackageFileMapper;
import com.yigongbao.module.design.mapper.DesignPackageFileScreenshotMapper;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.order.entity.OrderFileEntity;
import com.yigongbao.module.order.mapper.OrderFileMapper;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FormalOrderAssetManifestResolverTest {
    private final FileDetailMapper fileMapper = mock(FileDetailMapper.class);
    private final OrderFileMapper orderFileMapper = mock(OrderFileMapper.class);
    private final DesignPackageMapper packageMapper = mock(DesignPackageMapper.class);
    private final DesignPackageFileMapper packageFileMapper = mock(DesignPackageFileMapper.class);
    private final DesignPackageFileScreenshotMapper screenshotMapper = mock(DesignPackageFileScreenshotMapper.class);
    private final DesignModelMapper modelMapper = mock(DesignModelMapper.class);
    private final DesignInstructionMapper instructionMapper = mock(DesignInstructionMapper.class);
    private final DesignDrawingMapper drawingMapper = mock(DesignDrawingMapper.class);
    private final ProcessingApplicationMapper processingApplications = mock(ProcessingApplicationMapper.class);
    private final ProcessingApplicationDocumentMapper processingDocuments = mock(ProcessingApplicationDocumentMapper.class);
    private final ProductionRecordMapper productionMapper = mock(ProductionRecordMapper.class);
    private FormalOrderAssetManifestResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new FormalOrderAssetManifestResolver(fileMapper, orderFileMapper, packageMapper,
                packageFileMapper, screenshotMapper, modelMapper, instructionMapper, drawingMapper, productionMapper, processingApplications, processingDocuments);
        when(orderFileMapper.selectList(any())).thenReturn(List.of());
        when(packageMapper.selectList(any())).thenReturn(List.of());
        when(packageFileMapper.selectList(any())).thenReturn(List.of());
        when(screenshotMapper.selectList(any())).thenReturn(List.of());
        when(modelMapper.selectList(any())).thenReturn(List.of());
        when(instructionMapper.selectList(any())).thenReturn(List.of());
        when(drawingMapper.selectList(any())).thenReturn(List.of());
        when(productionMapper.selectList(any())).thenReturn(List.of());
        when(fileMapper.selectIncludingDeletedBatch(any())).thenAnswer(invocation ->
                invocation.<List<String>>getArgument(0).stream().map(fileMapper::selectIncludingDeleted)
                        .filter(java.util.Objects::nonNull).toList());
        when(fileMapper.selectIncludingDeletedBatchForUpdate(any())).thenAnswer(invocation ->
                invocation.<List<String>>getArgument(0).stream().map(fileMapper::selectIncludingDeletedForUpdate)
                        .filter(java.util.Objects::nonNull).toList());
    }

    @Test
    void missingArchivedVersionIsReportedAsARelationGap() {
        var app = new ProcessingApplicationEntity();
        app.setId(900L);
        app.setRevision(3);
        app.setArchivedDocumentId(901L);
        when(processingApplications.selectList(any())).thenReturn(List.of(app));
        var resolution = resolver.resolveWithGaps(order());
        assertThat(resolution.relationGaps()).hasSize(1);
        var doc = new ProcessingApplicationDocumentEntity();
        doc.setId(901L);
        doc.setApplicationId(900L);
        doc.setRevision(3);
        doc.setFileId("201");
        when(processingDocuments.selectList(any())).thenReturn(List.of(doc));
        when(fileMapper.selectIncludingDeleted("201")).thenReturn(file("201"));
        assertThat(resolver.resolve(order())).singleElement().satisfies(asset ->
                assertThat(asset.relations()).singleElement().satisfies(relation ->
                        assertThat(relation).containsEntry("relationKind", "PROCESSING_APPLICATION_DOCUMENT")));
    }

    @Test
    void resolvesAllFormalOrderRelationsAndPreservesFileMetadata() {
        OrderMainEntity order = order();
        OrderFileEntity direct = orderFile(100L, "201", "10.1");
        DesignPackageEntity pack = pack(200L, "202");
        DesignPackageFileEntity packageFile = packageFile(300L, 200L, "203");
        DesignPackageFileScreenshotEntity screenshot = screenshot(400L, 300L, "204");
        DesignModelEntity model = model(500L, "205");
        DesignInstructionEntity instruction = instruction(600L, 200L, "206", "207");
        DesignDrawingEntity drawing = drawing(700L, 200L, "208", "209", "210");
        ProductionRecordEntity flowCard = flowCard(800L, "https://cos.example/flow-card.xlsx");

        when(orderFileMapper.selectList(any())).thenReturn(List.of(direct));
        when(packageMapper.selectList(any())).thenReturn(List.of(pack));
        when(packageFileMapper.selectList(any())).thenReturn(List.of(packageFile));
        when(screenshotMapper.selectList(any())).thenReturn(List.of(screenshot));
        when(modelMapper.selectList(any())).thenReturn(List.of(model));
        when(instructionMapper.selectList(any())).thenReturn(List.of(instruction));
        when(drawingMapper.selectList(any())).thenReturn(List.of(drawing));
        when(productionMapper.selectList(any())).thenReturn(List.of(flowCard));
        when(fileMapper.selectIncludingDeleted(any())).thenAnswer(
                invocation -> file(invocation.getArgument(0, String.class)));
        when(fileMapper.selectList(any())).thenReturn(List.of(file("211")));

        List<ManifestAsset> assets = resolver.resolve(order);

        assertThat(assets).hasSize(11);
        assertThat(assets).extracting(ManifestAsset::assetId)
                .containsExactlyInAnyOrder("201", "202", "203", "204", "205", "206", "207", "208", "209", "210", "211");
        ManifestAsset directAsset = assets.stream().filter(item -> item.assetId().equals("201")).findFirst().orElseThrow();
        assertThat(directAsset.originalFilename()).isEqualTo("201.dcm");
        assertThat(directAsset.objectKey()).isEqualTo("orders/7/201.dcm");
        assertThat(directAsset.size()).isEqualTo(1024L);
        assertThat(directAsset.relations()).singleElement().satisfies(relation -> {
            assertThat(relation).containsEntry("relationKind", "ORDER_FILE");
            assertThat(relation).containsEntry("originalFileId", "201");
            assertThat(relation).containsEntry("relationValue", "10.1");
            assertThat(relation).containsKey("relationOwnerKey");
        });
        assertThat(assets.stream().filter(item -> item.assetId().equals("202")).findFirst().orElseThrow()
                .relations()).singleElement().satisfies(relation ->
                assertThat(relation).containsEntry("relationValue", "PK-200"));
        assertThat(assets.stream().filter(item -> item.assetId().equals("203")).findFirst().orElseThrow()
                .relations()).singleElement().satisfies(relation ->
                assertThat(relation).containsEntry("relationValue", "models/203.stl"));
        assertThat(assets.stream().filter(item -> item.assetId().equals("211")).findFirst().orElseThrow()
                .relations()).singleElement().satisfies(relation ->
                assertThat(relation).containsEntry("relationValue", null));
    }

    @ParameterizedTest
    @MethodSource("stableGapReasons")
    void degradedResolutionKeepsValidAssetsAndRecordsOnlyStableGapReasons(String reasonCode) {
        OrderFileEntity valid = orderFile(101L, "201", "10.2");
        when(fileMapper.selectIncludingDeleted("201")).thenReturn(file("201"));

        if (reasonCode.startsWith("URL_TARGET_")) {
            when(orderFileMapper.selectList(any())).thenReturn(List.of(valid));
            when(productionMapper.selectList(any())).thenReturn(
                    List.of(flowCard(100L, "https://cos.example/missing-flow.xlsx")));
            if (reasonCode.equals("URL_TARGET_NOT_FOUND")) {
                when(fileMapper.selectList(any())).thenReturn(List.of());
            } else {
                FileDetail first = file("202");
                FileDetail second = file("203");
                first.setUrl("https://cos.example/missing-flow.xlsx");
                second.setUrl("https://cos.example/missing-flow.xlsx");
                when(fileMapper.selectList(any())).thenReturn(List.of(first, second));
            }
        } else {
            OrderFileEntity broken = orderFile(100L, reasonCode.equals("FILE_ID_MISSING") ? null : "200", "10.1");
            when(orderFileMapper.selectList(any())).thenReturn(List.of(broken, valid));
            if (!reasonCode.equals("FILE_ID_MISSING") && !reasonCode.equals("FILE_RECORD_NOT_FOUND")) {
                FileDetail brokenFile = file("200");
                switch (reasonCode) {
                    case "FILE_RECORD_DELETED" -> brokenFile.setIsDeleted(1);
                    case "FILE_SIZE_MISSING" -> brokenFile.setSize(null);
                    case "OBJECT_KEY_MISSING" -> {
                        brokenFile.setBasePath(null);
                        brokenFile.setPath(null);
                        brokenFile.setFilename(null);
                        brokenFile.setUrl(null);
                    }
                    case "ORIGINAL_FILENAME_MISSING" -> {
                        brokenFile.setOriginalFilename(null);
                        brokenFile.setFilename(null);
                    }
                    default -> throw new AssertionError("unsupported fixture " + reasonCode);
                }
                when(fileMapper.selectIncludingDeleted("200")).thenReturn(brokenFile);
            }
        }

        OrderAssetResolution result = resolver.resolveWithGaps(order());

        assertThat(result.assets()).extracting(ManifestAsset::assetId).containsExactly("201");
        assertThat(result.relationGaps()).singleElement().satisfies(gap -> {
            assertThat(gap.reasonCode()).isEqualTo(reasonCode);
            assertThat(gap.sourceRecordId()).isEqualTo("100");
        });
    }

    @Test
    void sourceRelationWithoutStableIdFailsWholeDegradedManifest() {
        when(orderFileMapper.selectList(any())).thenReturn(List.of(orderFile(null, "200", "10.1")));
        when(fileMapper.selectIncludingDeleted("200")).thenReturn(file("200"));

        assertThatThrownBy(() -> resolver.resolveWithGaps(order()))
                .isInstanceOf(ManifestResolutionException.class)
                .hasMessageContaining("稳定主键");
    }

    @Test
    void conflictingDuplicateOwnerFailsWholeDegradedManifest() {
        when(orderFileMapper.selectList(any())).thenReturn(List.of(
                orderFile(100L, "200", "10.1"), orderFile(100L, "201", "10.1")));

        assertThatThrownBy(() -> resolver.resolveWithGaps(order()))
                .isInstanceOf(ManifestResolutionException.class)
                .hasMessageContaining("冲突");
    }

    @Test
    void databaseFailureIsNotConvertedToRelationGap() {
        IllegalStateException outage = new IllegalStateException("database unavailable");
        when(orderFileMapper.selectList(any())).thenThrow(outage);

        assertThatThrownBy(() -> resolver.resolveWithGaps(order()))
                .isSameAs(outage);
    }

    @Test
    void missingReferencedFileFailsClosedInsteadOfCreatingPartialManifest() {
        when(orderFileMapper.selectList(any())).thenReturn(List.of(orderFile(100L, "999", "10.1")));
        when(fileMapper.selectIncludingDeleted("999")).thenReturn(null);

        assertThatThrownBy(() -> resolver.resolve(order()))
                .isInstanceOf(ManifestResolutionException.class)
                .hasMessageContaining("999");
    }

    private static Stream<String> stableGapReasons() {
        return Stream.of("FILE_ID_MISSING", "FILE_RECORD_NOT_FOUND", "FILE_RECORD_DELETED",
                "FILE_SIZE_MISSING", "OBJECT_KEY_MISSING", "ORIGINAL_FILENAME_MISSING",
                "URL_TARGET_NOT_FOUND", "URL_TARGET_AMBIGUOUS");
    }

    private static OrderMainEntity order() {
        OrderMainEntity entity = new OrderMainEntity();
        entity.setId(7L);
        entity.setOrderCode("ORD-7");
        return entity;
    }

    private static OrderFileEntity orderFile(Long id, String fileId, String category) {
        OrderFileEntity entity = new OrderFileEntity();
        entity.setId(id);
        entity.setOrderId(7L);
        entity.setFileId(fileId);
        entity.setFileCategory(category);
        return entity;
    }

    private static DesignPackageEntity pack(Long id, String fileId) {
        DesignPackageEntity entity = new DesignPackageEntity();
        entity.setId(id);
        entity.setOrderId(7L);
        entity.setFileId(fileId);
        entity.setPackageCode("PK-" + id);
        return entity;
    }

    private static DesignPackageFileEntity packageFile(Long id, Long packageId, String fileId) {
        DesignPackageFileEntity entity = new DesignPackageFileEntity();
        entity.setId(id);
        entity.setPackageId(packageId);
        entity.setFileId(fileId);
        entity.setFilePath("models/" + fileId + ".stl");
        return entity;
    }

    private static DesignPackageFileScreenshotEntity screenshot(Long id, Long packageFileId, String fileId) {
        DesignPackageFileScreenshotEntity entity = new DesignPackageFileScreenshotEntity();
        entity.setId(id);
        entity.setPackageFileId(packageFileId);
        entity.setFileId(fileId);
        return entity;
    }

    private static DesignModelEntity model(Long id, String fileId) {
        DesignModelEntity entity = new DesignModelEntity();
        entity.setId(id);
        entity.setOrderId(7L);
        entity.setFileId(fileId);
        return entity;
    }

    private static DesignInstructionEntity instruction(Long id, Long packageId, String template, String revised) {
        DesignInstructionEntity entity = new DesignInstructionEntity();
        entity.setId(id);
        entity.setPackageId(packageId);
        entity.setTemplateFileId(template);
        entity.setRevisedFileId(revised);
        return entity;
    }

    private static DesignDrawingEntity drawing(Long id, Long packageId, String template, String qr, String revised) {
        DesignDrawingEntity entity = new DesignDrawingEntity();
        entity.setId(id);
        entity.setPackageId(packageId);
        entity.setTemplateFileId(template);
        entity.setQrFileId(qr);
        entity.setRevisedFileId(revised);
        return entity;
    }

    private static ProductionRecordEntity flowCard(Long id, String url) {
        ProductionRecordEntity entity = new ProductionRecordEntity();
        entity.setId(id);
        entity.setOrderId(7L);
        entity.setFlowCardFileUrl(url);
        return entity;
    }

    private static FileDetail file(String id) {
        FileDetail detail = new FileDetail();
        detail.setId(id);
        detail.setUrl(id.equals("211") ? "https://cos.example/flow-card.xlsx" : "https://cos.example/" + id);
        detail.setBasePath("orders/");
        detail.setPath("7/");
        detail.setFilename(id + ".dcm");
        detail.setOriginalFilename(id + ".dcm");
        detail.setSize(1024L);
        detail.setPlatform("cos");
        detail.setHashInfo("{\"sha256\":\"" + "a".repeat(64) + "\"}");
        detail.setIsDeleted(0);
        return detail;
    }
}
