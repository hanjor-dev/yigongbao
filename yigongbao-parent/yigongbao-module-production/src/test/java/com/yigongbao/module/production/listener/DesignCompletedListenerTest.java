package com.yigongbao.module.production.listener;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.product.mapper.ProductMapper;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignProductEntity;
import com.yigongbao.module.design.entity.DesignProductFileEntity;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.design.mapper.DesignProductFileMapper;
import com.yigongbao.module.design.mapper.DesignProductMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationItemMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationItemEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.process.mapper.ProductionProcessMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductModelMapper;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import com.yigongbao.module.production.product.entity.ProductionProductEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yigongbao.common.event.DesignCompletedEvent;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;

/**
 * 设计完成监听器单元测试
 *
 * @author hanjor
 * @date 2026-07-10
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DesignCompletedListenerTest {

    @Mock private OrderMainMapper orderMainMapper;
    @Mock private DesignPackageMapper designPackageMapper;
    @Mock private DesignProductMapper designProductMapper;
    @Mock private DesignProductFileMapper designProductFileMapper;
    @Mock private ProcessingApplicationMapper applicationMapper;
    @Mock private ProcessingApplicationItemMapper applicationItemMapper;
    @Mock private ProcessingApplicationDocumentMapper applicationDocumentMapper;
    @Mock private ProductionRecordMapper recordMapper;
    @Mock private ProductionProductMapper productMapper;
    @Mock private ProductionProductModelMapper productModelMapper;
    @Mock private ProductionProcessMapper processMapper;
    @Mock private CodeGeneratorService codeGeneratorService;
    @Mock private ProductMapper basicProductMapper;
    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private DesignCompletedListener listener;

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void mixedHandoffUsesEachPackagesSourceAndProcesses(int parentType) {
        var order = new OrderMainEntity();
        order.setId(20L);
        order.setOrderType(parentType);
        order.setNeedsPhysicalDelivery(1);
        var medical = new DesignPackageEntity();
        medical.setId(10L);
        when(designPackageMapper.selectAssociatedType(20L, 10L)).thenReturn(1);
        var nonMedical = new DesignPackageEntity();
        nonMedical.setId(11L);
        when(designPackageMapper.selectAssociatedType(20L, 11L)).thenReturn(2);
        when(orderMainMapper.selectByIdForUpdate(20L)).thenReturn(order);
        when(designPackageMapper.selectList(any())).thenReturn(List.of(medical, nonMedical));

        var design = new DesignProductEntity();
        design.setId(21L);
        design.setProductId(31L);
        design.setProductName("器械模型");
        design.setProductCategory("17.1");
        var model = new DesignProductFileEntity();
        model.setDesignProductId(21L);
        model.setPackageFileId(41L);
        when(designProductMapper.selectList(any())).thenReturn(List.of(design));
        when(designProductFileMapper.selectList(any())).thenReturn(List.of(model));
        var application = new ProcessingApplicationEntity();
        application.setId(5L);
        application.setOrderId(20L);
        application.setPackageId(11L);
        application.setStatus("ARCHIVED");
        application.setRevision(1);
        application.setArchivedDocumentId(81L);
        var archive = new ProcessingApplicationDocumentEntity();
        archive.setId(81L);
        archive.setApplicationId(5L);
        archive.setRevision(1);
        archive.setFileId("application-xlsx");
        when(applicationMapper.selectOne(any())).thenReturn(application);
        when(applicationDocumentMapper.selectOne(any())).thenReturn(archive);
        when(applicationItemMapper.selectList(any())).thenReturn(List.of(sourceItem(51L, 42L, 2)));
        when(recordMapper.insert(any(ProductionRecordEntity.class))).thenAnswer(call -> {
            ProductionRecordEntity card = call.getArgument(0);
            card.setId(100 + card.getDesignPackageId());
            return 1;
        });
        listener.onDesignCompleted(new DesignCompletedEvent(this, 20L, List.of(10L, 11L)));

        var cards = ArgumentCaptor.forClass(ProductionRecordEntity.class);
        verify(recordMapper, times(2)).insert(cards.capture());
        var medicalCard = cards.getAllValues().get(0);
        assertEquals(1, medicalCard.getOrderType());
        assertEquals(31L, medicalCard.getProductId());
        assertNull(medicalCard.getProcessingApplicationId());
        assertEquals("17.1", medicalCard.getProductCategory());
        var nonMedicalCard = cards.getAllValues().get(1);
        assertEquals(2, nonMedicalCard.getOrderType());
        assertNull(nonMedicalCard.getProductId());
        assertEquals(5L, nonMedicalCard.getProcessingApplicationId());
        var products = ArgumentCaptor.forClass(ProductionProductEntity.class);
        verify(productMapper, times(3)).insert(products.capture());
        assertEquals(List.of(41L, 42L, 42L), products.getAllValues().stream()
                .map(ProductionProductEntity::getPrintFileId).toList());
        verifyNoInteractions(productModelMapper);
        var processes = ArgumentCaptor.forClass(com.yigongbao.module.production.process.entity.ProductionProcessEntity.class);
        verify(processMapper, times(7)).insert(processes.capture());
        assertEquals(List.of("print", "wash", "cure", "clean_dry", "pack"), processes.getAllValues().stream()
                .filter(p -> p.getProductionRecordId().equals(110L)).map(p -> p.getProcessType()).toList());
        assertEquals(List.of("print", "pack"), processes.getAllValues().stream()
                .filter(p -> p.getProductionRecordId().equals(111L)).map(p -> p.getProcessType()).toList());
        assertThrows(BusinessException.class, () -> listener.onDesignCompleted(new DesignCompletedEvent(this, 20L)));
        when(recordMapper.selectList(any())).thenReturn(List.of(nonMedicalCard));
        assertThrows(BusinessException.class, () ->
                listener.onDesignCompleted(new DesignCompletedEvent(this, 20L, List.of(10L, 11L))));
        verify(recordMapper, times(2)).insert(any(ProductionRecordEntity.class));
        // 即使卡头仍在，重放也不能把缺少生产件的医疗包视为交接成功。
        when(designPackageMapper.selectList(any())).thenReturn(List.of(medical));
        when(recordMapper.selectList(any())).thenReturn(List.of(medicalCard));
        when(productMapper.selectList(any())).thenReturn(List.of());
        assertThrows(BusinessException.class, () ->
                listener.onDesignCompleted(new DesignCompletedEvent(this, 20L, List.of(10L))));
    }

    @Test
    void selectedMedicalPackageCannotSilentlyDisappearFromHandoff() {
        var order = new OrderMainEntity();
        order.setId(20L);
        order.setOrderType(1);
        var pkg = new DesignPackageEntity();
        pkg.setId(10L);
        when(orderMainMapper.selectByIdForUpdate(20L)).thenReturn(order);
        when(designPackageMapper.selectList(any())).thenReturn(List.of(pkg));
        assertThrows(BusinessException.class, () ->
                listener.onDesignCompleted(new DesignCompletedEvent(this, 20L, List.of(10L, 11L))));
        assertThrows(BusinessException.class, () ->
                listener.onDesignCompleted(new DesignCompletedEvent(this, 20L, List.of(10L))));
        verify(recordMapper, never()).insert(any(ProductionRecordEntity.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 99, 100})
    void createsOneFinishedProductPerCopyOfAMultiModelDesign(int quantity) {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(3735L);
        order.setOrderType(1);
        DesignPackageEntity pkg = new DesignPackageEntity();
        pkg.setId(2789L);
        when(designPackageMapper.selectAssociatedType(3735L, 2789L)).thenReturn(1);
        DesignProductEntity design = new DesignProductEntity();
        design.setId(5298L);
        design.setProductId(15L);
        design.setProductName("定制式3D打印骨模型");
        design.setSpecName("KG");
        design.setQuantity(quantity);

        DesignProductFileEntity hip = new DesignProductFileEntity();
        hip.setDesignProductId(design.getId());
        hip.setPackageFileId(6657L);
        hip.setPackageFileName("髋骨.stl");
        hip.setSortOrder(0);
        DesignProductFileEntity femur = new DesignProductFileEntity();
        femur.setDesignProductId(design.getId());
        femur.setPackageFileId(6656L);
        femur.setPackageFileName("股骨.stl");
        femur.setSortOrder(1);

        when(orderMainMapper.selectByIdForUpdate(order.getId())).thenReturn(order);
        when(designPackageMapper.selectList(any())).thenReturn(List.of(pkg));
        when(designProductMapper.selectList(any())).thenReturn(List.of(design));
        when(designProductFileMapper.selectList(any())).thenReturn(List.of(hip, femur));
        var nextProductId = new java.util.concurrent.atomic.AtomicLong(7000L);
        when(productMapper.insert(any(ProductionProductEntity.class))).thenAnswer(invocation -> {
            invocation.<ProductionProductEntity>getArgument(0).setId(nextProductId.incrementAndGet());
            return 1;
        });
        when(codeGeneratorService.generate(anyString())).thenReturn("PR-TEST");
        when(recordMapper.insert(any(ProductionRecordEntity.class))).thenAnswer(invocation -> {
            invocation.<ProductionRecordEntity>getArgument(0).setId(2739L);
            return 1;
        });

        DesignCompletedEvent event = new DesignCompletedEvent(this, order.getId());
        if (quantity == 100) {
            assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event));
            verify(productMapper, never()).insert(any(ProductionProductEntity.class));
            return;
        }
        listener.onDesignCompleted(event);

        ArgumentCaptor<ProductionProductEntity> products = ArgumentCaptor.forClass(ProductionProductEntity.class);
        verify(productMapper, times(quantity)).insert(products.capture());
        List<ProductionProductEntity> details = products.getAllValues();
        assertEquals(quantity, details.stream().filter(p -> Long.valueOf(6657L).equals(p.getPrintFileId())
                && "髋骨.stl".equals(p.getFileName())).count());
        assertTrue(details.stream().allMatch(p -> Long.valueOf(2739L).equals(p.getProductionRecordId())
                && "KG".equals(p.getSpecName()) && p.getProductNo() == null && p.getWeight() == null));
        ArgumentCaptor<ProductionRecordEntity> record = ArgumentCaptor.forClass(ProductionRecordEntity.class);
        verify(recordMapper).updateById(record.capture());
        assertEquals(quantity, record.getValue().getTotalProductCount());
        for (var piece : details) {
            verify(productModelMapper).insertForProduct(piece.getId(), 5298L, List.of(hip, femur));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 98, 99})
    void nonMedicalPackageCreatesOneCardWithFrozenRowsAndRealFileIds(int quantity) {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(20L);
        order.setOrderType(2);
        DesignPackageEntity pkg = new DesignPackageEntity();
        pkg.setId(10L);
        pkg.setBatchId(30L);
        when(designPackageMapper.selectAssociatedType(20L, 10L)).thenReturn(2);
        ProcessingApplicationEntity application = new ProcessingApplicationEntity();
        application.setId(5L);
        application.setPackageId(10L);
        application.setOrderId(20L);
        application.setStatus("ARCHIVED");
        application.setRevision(3);
        application.setArchivedDocumentId(80L);
        application.setDeliveryTime(java.time.LocalDateTime.of(2026, 12, 1, 18, 0));
        ProcessingApplicationDocumentEntity document = new ProcessingApplicationDocumentEntity();
        document.setId(80L);
        document.setApplicationId(5L);
        document.setRevision(3);
        document.setFileId("frozen-xlsx");
        ProcessingApplicationItemEntity first = sourceItem(11L, 100L, quantity);
        first.setProductName("样件");
        first.setSpecName("标准型");
        first.setColorName("白色");
        ProcessingApplicationItemEntity second = sourceItem(12L, 200L, 1);
        when(orderMainMapper.selectByIdForUpdate(20L)).thenReturn(order);
        when(designPackageMapper.selectList(any())).thenReturn(List.of(pkg));
        when(applicationMapper.selectOne(any())).thenReturn(application);
        when(applicationDocumentMapper.selectOne(any())).thenReturn(document);
        when(applicationItemMapper.selectList(any())).thenReturn(List.of(first, second));
        when(codeGeneratorService.generate(anyString())).thenReturn("PR");
        when(recordMapper.insert(any(ProductionRecordEntity.class))).thenAnswer(call -> {
            call.<ProductionRecordEntity>getArgument(0).setId(50L);
            return 1;
        });
        var event = new DesignCompletedEvent(this, 20L, List.of(10L));
        if (quantity == 99) {
            assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event));
            verify(recordMapper, never()).insert(any(ProductionRecordEntity.class));
            return;
        }
        listener.onDesignCompleted(event);
        var newCard = ArgumentCaptor.forClass(ProductionRecordEntity.class);
        verify(recordMapper).insert(newCard.capture());
        var card = newCard.getValue();
        assertEquals(5L, card.getProcessingApplicationId());
        assertEquals(30L, card.getBatchId());
        assertEquals(application.getDeliveryTime(), card.getExpectedDeliveryDate());
        assertNull(card.getProductId());
        assertEquals(2030, card.getStatus());
        assertEquals(quantity + 1, card.getTotalProductCount());
        var pieces = ArgumentCaptor.forClass(ProductionProductEntity.class);
        verify(productMapper, times(quantity + 1)).insert(pieces.capture());
        assertEquals(quantity, pieces.getAllValues().stream().filter(p -> p.getProcessingItemId() == 11L
                && p.getPrintFileId() == 100L && "resin".equals(p.getMaterialName())
                && "样件".equals(p.getProductName()) && "标准型".equals(p.getSpecName()) && "白色".equals(p.getColorName())).count());
        assertEquals(1, pieces.getAllValues().stream().filter(p -> p.getProcessingItemId() == 12L
                && p.getPrintFileId() == 200L).count());
        var processes = ArgumentCaptor.forClass(com.yigongbao.module.production.process.entity.ProductionProcessEntity.class);
        verify(processMapper, times(2)).insert(processes.capture());
        assertEquals(List.of("print", "pack"), processes.getAllValues().stream().map(p -> p.getProcessType()).toList());

        when(recordMapper.selectList(any())).thenReturn(List.of(card));
        when(productMapper.selectList(any())).thenReturn(pieces.getAllValues());
        when(processMapper.selectList(any())).thenReturn(processes.getAllValues());
        listener.onDesignCompleted(event);
        verify(recordMapper, times(1)).insert(any(ProductionRecordEntity.class));
        card.setOrderType(1);
        assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event));
        card.setOrderType(2);
        when(processMapper.selectList(any())).thenReturn(List.of());
        assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event));
        when(processMapper.selectList(any())).thenReturn(processes.getAllValues());
        when(productMapper.selectList(any())).thenReturn(List.of());
        assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event));
    }

    private ProcessingApplicationItemEntity sourceItem(long id, long file, int quantity) {
        var row = new ProcessingApplicationItemEntity();
        row.setId(id);
        row.setApplicationId(5L);
        row.setPackageFileId(file);
        row.setFileName("same.stl");
        row.setMaterialCode("white");
        row.setMaterialName("resin");
        row.setQuantity(quantity);
        return row;
    }

    @Test
    void testGroupDesignProductsByProductId() throws Exception {
        // Arrange: 准备测试数据
        Long packageId = 1L;

        // 模拟3个设计产品：2个产品101 + 1个产品102
        DesignProductEntity product1 = new DesignProductEntity();
        product1.setId(1L);
        product1.setProductId(101L);
        product1.setProductName("模型A");

        DesignProductEntity product2 = new DesignProductEntity();
        product2.setId(2L);
        product2.setProductId(101L);
        product2.setProductName("模型B");

        DesignProductEntity product3 = new DesignProductEntity();
        product3.setId(3L);
        product3.setProductId(102L);
        product3.setProductName("导板A");

        when(designProductMapper.selectList(any())).thenReturn(Arrays.asList(product1, product2, product3));

        // Act: 使用反射调用私有方法
        Method method = DesignCompletedListener.class.getDeclaredMethod("groupByProductId", Long.class);
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Long, List<DesignProductEntity>> grouped = (Map<Long, List<DesignProductEntity>>) method.invoke(listener, packageId);

        // Assert: 验证分组结果
        assertNotNull(grouped);
        assertEquals(2, grouped.size());
        assertTrue(grouped.containsKey(101L));
        assertTrue(grouped.containsKey(102L));
        assertEquals(2, grouped.get(101L).size());
        assertEquals(1, grouped.get(102L).size());
    }

    @Test
    void testOnDesignCompleted_SplitByProductId() {
        // Arrange
        Long orderId = 1L;
        Long packageId = 1L;

        OrderMainEntity order = new OrderMainEntity();
        order.setId(orderId);
        order.setOrderCode("ORD001");
        order.setOrderType(1);

        DesignPackageEntity pkg = new DesignPackageEntity();
        pkg.setId(packageId);
        when(designPackageMapper.selectAssociatedType(orderId, packageId)).thenReturn(1);
        pkg.setPackageCode("PKG001");

        when(orderMainMapper.selectByIdForUpdate(orderId)).thenReturn(order);
        when(designPackageMapper.selectList(any())).thenReturn(Arrays.asList(pkg));

        // 模拟2个产品101 + 1个产品102
        DesignProductEntity product1 = new DesignProductEntity();
        product1.setId(1L);
        product1.setProductId(101L);
        product1.setProductName("产品A");
        product1.setQuantity(1);

        DesignProductEntity product2 = new DesignProductEntity();
        product2.setId(2L);
        product2.setProductId(101L);
        product2.setProductName("产品A");
        product2.setQuantity(1);

        DesignProductEntity product3 = new DesignProductEntity();
        product3.setId(3L);
        product3.setProductId(102L);
        product3.setProductName("产品B");
        product3.setQuantity(1);

        when(designProductMapper.selectList(any())).thenReturn(
            Arrays.asList(product1, product2, product3));

        // Mock幂等性检查返回null（不存在）
        when(recordMapper.selectOne(any())).thenReturn(null);

        // Mock编码生成器
        when(codeGeneratorService.generate(anyString())).thenReturn("MOCK_CODE");

        // Act
        listener.onDesignCompleted(new DesignCompletedEvent(this, orderId));

        // Assert: 应该创建2张流转卡（产品101一张，产品102一张）
        verify(recordMapper, times(2)).insert(any(ProductionRecordEntity.class));
    }

    @Test
    void testOnDesignCompleted_SingleProductId() {
        // Arrange: 只有一种产品
        Long orderId = 1L;
        Long packageId = 1L;

        OrderMainEntity order = new OrderMainEntity();
        order.setId(orderId);
        order.setOrderCode("ORD001");
        order.setOrderType(1);

        DesignPackageEntity pkg = new DesignPackageEntity();
        pkg.setId(packageId);
        when(designPackageMapper.selectAssociatedType(orderId, packageId)).thenReturn(1);
        pkg.setPackageCode("PKG001");

        when(orderMainMapper.selectByIdForUpdate(orderId)).thenReturn(order);
        when(designPackageMapper.selectList(any())).thenReturn(Arrays.asList(pkg));

        // 模拟3个相同产品101的设计产品
        DesignProductEntity product1 = new DesignProductEntity();
        product1.setId(1L);
        product1.setProductId(101L);
        product1.setProductName("产品A");
        product1.setQuantity(1);

        DesignProductEntity product2 = new DesignProductEntity();
        product2.setId(2L);
        product2.setProductId(101L);
        product2.setProductName("产品A");
        product2.setQuantity(1);

        DesignProductEntity product3 = new DesignProductEntity();
        product3.setId(3L);
        product3.setProductId(101L);
        product3.setProductName("产品A");
        product3.setQuantity(1);

        when(designProductMapper.selectList(any())).thenReturn(
            Arrays.asList(product1, product2, product3));

        when(recordMapper.selectOne(any())).thenReturn(null);
        when(codeGeneratorService.generate(anyString())).thenReturn("MOCK_CODE");

        // Act
        listener.onDesignCompleted(new DesignCompletedEvent(this, orderId));

        // Assert: 应该只创建1张流转卡（产品101）
        verify(recordMapper, times(1)).insert(any(ProductionRecordEntity.class));
        var pieces = ArgumentCaptor.forClass(ProductionProductEntity.class);
        verify(productMapper, times(3)).insert(pieces.capture());
        assertTrue(pieces.getAllValues().stream().allMatch(p -> p.getPrintFileId() == null && p.getFileName() == null));
        verifyNoInteractions(productModelMapper);
    }

    @Test
    void testOnDesignCompleted_EmptyPackage() {
        // Arrange: 数据包无设计产品
        Long orderId = 1L;
        Long packageId = 1L;

        OrderMainEntity order = new OrderMainEntity();
        order.setId(orderId);
        order.setOrderCode("ORD001");
        order.setOrderType(1);

        DesignPackageEntity pkg = new DesignPackageEntity();
        pkg.setId(packageId);
        when(designPackageMapper.selectAssociatedType(orderId, packageId)).thenReturn(1);
        pkg.setPackageCode("PKG001");

        when(orderMainMapper.selectByIdForUpdate(orderId)).thenReturn(order);
        when(designPackageMapper.selectList(any())).thenReturn(Arrays.asList(pkg));

        // 模拟空的设计产品列表
        when(designProductMapper.selectList(any())).thenReturn(Collections.emptyList());

        // Act
        assertThrows(BusinessException.class, () -> listener.onDesignCompleted(new DesignCompletedEvent(this, orderId)));

        // Assert: 应该不创建流转卡
        verify(recordMapper, never()).insert(any(ProductionRecordEntity.class));
    }

    @Test
    void testOnDesignCompleted_IdempotencyCheck() {
        // Arrange: 产品101流转卡已存在，只应创建产品102流转卡
        Long orderId = 1L;
        Long packageId = 1L;

        OrderMainEntity order = new OrderMainEntity();
        order.setId(orderId);
        order.setOrderCode("ORD001");
        order.setOrderType(1);

        DesignPackageEntity pkg = new DesignPackageEntity();
        pkg.setId(packageId);
        when(designPackageMapper.selectAssociatedType(orderId, packageId)).thenReturn(1);
        pkg.setPackageCode("PKG001");

        when(orderMainMapper.selectByIdForUpdate(orderId)).thenReturn(order);
        when(designPackageMapper.selectList(any())).thenReturn(Arrays.asList(pkg));

        // 模拟2个产品101 + 1个产品102
        DesignProductEntity product1 = new DesignProductEntity();
        product1.setId(1L);
        product1.setProductId(101L);
        product1.setProductName("产品A");
        product1.setQuantity(1);

        DesignProductEntity product2 = new DesignProductEntity();
        product2.setId(2L);
        product2.setProductId(101L);
        product2.setProductName("产品A");
        product2.setQuantity(1);

        DesignProductEntity product3 = new DesignProductEntity();
        product3.setId(3L);
        product3.setProductId(102L);
        product3.setProductName("产品B");
        product3.setQuantity(1);

        when(designProductMapper.selectList(any())).thenReturn(
            Arrays.asList(product1, product2, product3));

        // 模拟产品101流转卡已存在
        ProductionRecordEntity existingRecord = new ProductionRecordEntity();
        existingRecord.setId(100L);
        existingRecord.setRecordNo("REC001");
        existingRecord.setOrderType(1);
        existingRecord.setProductId(101L);
        existingRecord.setProductName("产品A");

        // 批量查询返回已存在的产品101流转卡（新实现使用selectList批量查询）
        when(recordMapper.selectList(any())).thenReturn(Arrays.asList(existingRecord));
        when(codeGeneratorService.generate(anyString())).thenReturn("MOCK_CODE");

        // Act
        listener.onDesignCompleted(new DesignCompletedEvent(this, orderId));

        // Assert: 应该只创建1张流转卡（跳过产品101，只创建产品102）
        verify(recordMapper, times(1)).insert(any(ProductionRecordEntity.class));
    }
}
