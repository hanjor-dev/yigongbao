package com.yigongbao.module.production.listener;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.yigongbao.module.design.helper.PackageProductionQualifications;
import com.yigongbao.module.system.org.mapper.OrgMapper;
import org.springframework.transaction.support.TransactionTemplate;
import com.yigongbao.common.event.DesignCompletedEvent;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.framework.config.MybatisPlusConfig;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.device.mapper.DeviceMapper;
import com.yigongbao.module.basic.product.mapper.ProductMapper;
import com.yigongbao.module.design.mapper.*;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.process.mapper.ProductionProcessMapper;
import com.yigongbao.module.production.helper.ProductLedgerExcelBuilder;
import com.yigongbao.module.production.product.mapper.ProductionProductMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductModelMapper;
import com.yigongbao.module.production.product.service.IProductNumberService;
import com.yigongbao.module.production.product.service.impl.ProductNumberServiceImpl;
import com.yigongbao.module.production.record.dto.ProductLedgerExportDTO;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import com.yigongbao.module.production.warehouse.dto.ListWarehouseDTO;
import com.yigongbao.module.production.warehouse.dto.ListWarehouseProductDTO;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;

import cn.dev33.satoken.stp.StpUtil;
import com.yigongbao.common.enums.DataScopeTypeEnum;
import com.yigongbao.flow.service.FlowStatusColorResolver;
import com.yigongbao.module.order.service.OrderMainService;
import com.yigongbao.module.production.product.dto.ProductionProductPageDTO;
import com.yigongbao.module.production.product.service.impl.ProductionProductServiceImpl;
import com.yigongbao.module.production.warehouse.dto.WarehouseStatisticsQueryDTO;
import com.yigongbao.module.system.user.mapper.UserMapper;
import com.yigongbao.module.system.user.service.UserHospitalService;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 指向已应用迁移的临时 MySQL 库。仅插入带唯一标记的合成数据。 */
@SpringJUnitConfig(ProcessingApplicationCardMySqlTest.Config.class)
@EnabledIfEnvironmentVariable(named = "YGB_PRODUCTION_IT_URL", matches = "jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/ygb_production_it_[A-Za-z0-9_]+")
public class ProcessingApplicationCardMySqlTest {
    @Autowired private DesignCompletedListener listener;
    @Autowired private OrderMainMapper orders;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DesignPackageMapper packages;
    @Autowired private ProductionRecordMapper records;
    @Autowired private ProductionProductMapper products;
    @Autowired private ProductionProductModelMapper models;
    @Autowired private IProductNumberService numbers;
    @Autowired private OrgMapper organizations;
    @Autowired private PlatformTransactionManager transactions;
    private long id;

    @BeforeEach
    void setup() {
        id = ThreadLocalRandom.current().nextLong(100000000000L, 999999999999L);
        jdbc.update("INSERT INTO order_main(id,order_code,public_order_code,order_type,business_type,org_id) VALUES (?,?,?,2,'11.2',?)",
                id, "IT-" + id, String.valueOf(id), id);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Transactional
    void displayedProductNameFiltersProductDetailsAndBothWarehouseListsAndCounters(boolean numericOrderCode) {
        insertMedical(id);
        listener.onDesignCompleted(new DesignCompletedEvent(this, id, List.of(id)));
        String real = numericOrderCode ? Long.toString(id) : "R." + id;
        String visible = "YG" + Long.toString(id).substring(2);
        String originalName = "模型" + real + "-骨板-" + real + "0";
        String shownName = "模型" + visible + "-骨板-" + real + "0";
        jdbc.update("UPDATE order_main SET order_code=?,public_order_code=? WHERE id=?", real, visible, id);
        jdbc.update("UPDATE production_record SET status=6020 WHERE order_id=?", id);
        jdbc.update("UPDATE production_product SET product_name=? WHERE production_record_id IN "
                + "(SELECT id FROM production_record WHERE order_id=?)", originalName, id);

        var scope = mock(UserHospitalService.class);
        when(scope.getDataScopeType(1L)).thenReturn(DataScopeTypeEnum.ALL);
        var orderService = mock(OrderMainService.class);
        when(orderService.listByIds(anyCollection())).thenReturn(List.of(orders.selectById(id)));
        var service = new ProductionProductServiceImpl(records, models, orderService, packages, mock(UserMapper.class),
                scope, mock(FlowStatusColorResolver.class));
        ReflectionTestUtils.setField(service, "baseMapper", products);
        try (var login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            for (String keyword : List.of(shownName, originalName, "骨板-" + real + "0")) {
                int expected = keyword.equals(originalName) ? 0 : 1;
                var detail = new ProductionProductPageDTO();
                detail.setKeyword(keyword);
                var productPage = service.pageProductDetails(detail);
                assertEquals(expected, productPage.getTotal());
                var productRows = productPage.getRecords();
                assertEquals(expected, productRows.size(), "生产产品明细 " + keyword);
                var pieces = new ListWarehouseProductDTO();
                pieces.setKeyword(keyword);
                var warehousePage = records.listWarehouseProducts(new Page<>(1, 10), pieces);
                assertEquals(expected, warehousePage.getTotal());
                var warehouseRows = warehousePage.getRecords();
                assertEquals(expected, warehouseRows.size(), "仓储产品 " + keyword);
                if (expected == 1) {
                    assertEquals(shownName, productRows.getFirst().getProductName());
                    assertEquals(shownName, warehouseRows.getFirst().getProductName());
                }
                var cards = new ListWarehouseDTO();
                cards.setKeyword(keyword);
                assertEquals(expected, records.listWarehouse(new Page<>(1, 10), cards).getRecords().size(), "仓储流转卡 " + keyword);
                var stats = new WarehouseStatisticsQueryDTO();
                stats.setKeyword(keyword);
                var buckets = records.selectWarehouseStatistics(stats);
                assertEquals((long) expected, buckets.getTotal(), "仓储总数 " + keyword);
                assertEquals((long) expected, buckets.getWarehoused(), "已入库 " + keyword);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Transactional
    void warehouseWithoutAnActiveOrderKeepsCardButWithholdsDerivedNames(boolean softDeleted) {
        insertMedical(id);
        listener.onDesignCompleted(new DesignCompletedEvent(this, id, List.of(id)));
        String realCode = "IT-" + id;
        String recordNo = "WH-" + id;
        jdbc.update("UPDATE production_product SET product_name=? WHERE production_record_id IN "
                + "(SELECT id FROM production_record WHERE order_id=?)", "骨板-" + realCode, id);
        jdbc.update("UPDATE production_record SET status=6020,record_no=? WHERE order_id=?", recordNo, id);
        if (softDeleted) jdbc.update("UPDATE order_main SET is_deleted=1 WHERE id=?", id);
        else jdbc.update("UPDATE production_record SET order_id=? WHERE order_id=?", id + 1, id);
        for (String keyword : List.of(realCode, recordNo)) {
            int count = keyword.equals(recordNo) ? 1 : 0;
            var productsQuery = new ListWarehouseProductDTO();
            productsQuery.setKeyword(keyword);
            var found = records.listWarehouseProducts(new Page<>(1, 10), productsQuery).getRecords();
            assertEquals(count, found.size(), "仓储产品 " + keyword);
            if (count == 1) {
                assertNull(found.getFirst().getProductName());
                assertNull(found.getFirst().getOrderNo());
            }
            var cards = new ListWarehouseDTO();
            cards.setKeyword(keyword);
            assertEquals(count, records.listWarehouse(new Page<>(1, 10), cards).getRecords().size());
            var stats = new WarehouseStatisticsQueryDTO();
            stats.setKeyword(keyword);
            var buckets = records.selectWarehouseStatistics(stats);
            assertEquals((long) count, buckets.getTotal());
            assertEquals((long) count, buckets.getWarehoused());
        }
    }

    @Test
    @Transactional
    void warehousePagesCountCardsAndAggregateOnlyProductsMatchingAllFilters() {
        insertApplication(id, 2);
        insertApplication(id + 1, 2);
        listener.onDesignCompleted(new DesignCompletedEvent(this, id, List.of(id, id + 1)));
        List<Long> cardIds = jdbc.queryForList("SELECT id FROM production_record WHERE order_id=? ORDER BY id DESC",
                Long.class, id);
        jdbc.update("UPDATE production_record SET create_time='2026-01-01' WHERE order_id=?", id);
        String keyword = "PIECE-" + id;
        for (long cardId : cardIds) {
            var pieces = jdbc.queryForList("SELECT id FROM production_product WHERE production_record_id=? ORDER BY id",
                    Long.class, cardId);
            jdbc.update("UPDATE production_product SET product_no=?,status='warehoused',warehouse_in_time='2026-01-01' WHERE id=?",
                    keyword + "-" + pieces.getFirst(), pieces.getFirst());
            jdbc.update("UPDATE production_product SET status='warehouse_out',warehouse_in_time='2026-02-01' WHERE id=?",
                    pieces.getLast());
        }
        var query = new ListWarehouseDTO();
        query.setKeyword(keyword);
        for (int number = 1; number <= 2; number++) {
            var page = records.listWarehouse(new Page<>(number, 1), query);
            assertEquals(2, page.getTotal());
            assertEquals(1, page.getRecords().size());
            var row = page.getRecords().getFirst();
            assertEquals(cardIds.get(number - 1), row.getRecordId());
            assertEquals(1, row.getTotalCount());
            assertEquals(1, row.getWarehousedCount());
            assertEquals(0, row.getWarehouseOutCount());
        }
        query.setWarehouseInTimeStart(java.time.LocalDateTime.of(2026, 2, 1, 0, 0));
        var empty = records.listWarehouse(new Page<>(1, 1), query);
        assertEquals(0, empty.getTotal());
        assertTrue(empty.getRecords().isEmpty());
    }

    @Test
    void failingSecondPackageRollsBackFirstCardAndAllItsChildren() {
        insertApplication(id, 3);
        insertApplication(id + 1, 100);
        var event = new DesignCompletedEvent(this, id, List.of(id, id + 1));
        assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM production_record WHERE order_id=?", Integer.class, id));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM production_product WHERE processing_item_id=?", Integer.class, id));
        jdbc.update("UPDATE design_processing_application_item SET quantity=1 WHERE id=?", id + 1);
        listener.onDesignCompleted(event);
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM production_record WHERE order_id=?", Integer.class, id));
    }

    @Test
    void wrongPackageSourcesCannotLeaveEitherHalfOfAMixedHandoff() {
        insertMedical(id);
        jdbc.update("INSERT INTO design_product_file(design_product_id,package_file_id,package_file_name) VALUES (?,?,'second.stl')",
                id, id + 2);
        insertApplication(id + 1, 2);
        jdbc.update("UPDATE design_processing_application SET status='DRAFT' WHERE id=?", id + 1);
        var event = new DesignCompletedEvent(this, id, List.of(id, id + 1));
        assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM production_record WHERE order_id=?", Integer.class, id));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM production_product WHERE print_file_id=?", Integer.class, id));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM production_product_model WHERE design_product_id=?", Integer.class, id));
        jdbc.update("UPDATE design_processing_application SET status='ARCHIVED' WHERE id=?", id + 1);
        listener.onDesignCompleted(event);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM production_record WHERE order_id=?", Integer.class, id));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM production_product_model WHERE design_product_id=?", Integer.class, id));
    }

    @Test
    @Transactional
    void twoCopiesOfAMultiModelDesignKeepSeparateNumbersAndWeightsInTheLedger() throws Exception {
        insertMedical(id);
        jdbc.update("UPDATE design_product SET quantity=2 WHERE id=?", id);
        jdbc.update("UPDATE design_product_file SET package_file_name='股骨.stl', sort_order=90 WHERE design_product_id=?", id);
        jdbc.update("INSERT INTO design_product_file(design_product_id,package_file_id,package_file_name,sort_order) VALUES (?,?,'髋骨.stl',30)",
                id, id + 1);
        jdbc.update("INSERT INTO design_product_file(design_product_id,package_file_id,package_file_name,sort_order) VALUES (?,?,'胫骨.stl',90)",
                id, id - 1);
        var event = new DesignCompletedEvent(this, id, List.of(id));
        listener.onDesignCompleted(event);
        listener.onDesignCompleted(event);

        long cardId = jdbc.queryForObject("SELECT id FROM production_record WHERE order_id=? AND total_product_count=2", Long.class, id);
        var pieceIds = jdbc.queryForList("SELECT id FROM production_product WHERE production_record_id=? ORDER BY id", Long.class, cardId);
        assertEquals(2, pieceIds.size());
        var flowCardFiles = models.listFilesForRecord(cardId);
        for (long pieceId : pieceIds) {
            assertEquals(List.of("髋骨.stl", "股骨.stl", "胫骨.stl"), flowCardFiles.stream()
                    .filter(model -> model.productId() == pieceId)
                    .map(ProductionProductModelMapper.ModelFile::fileName).toList());
            assertEquals(id + 1, jdbc.queryForObject("SELECT print_file_id FROM production_product WHERE id=? AND file_name='髋骨.stl'", Long.class, pieceId));
            assertEquals(List.of(id + 1, id, id - 1), jdbc.queryForList("""
                    SELECT print_file_id FROM production_product_model
                    WHERE production_product_id=? AND design_product_id=? AND legacy_product_id IS NULL
                      AND legacy_product_no IS NULL AND legacy_weight IS NULL
                      AND ((sort_order=0 AND file_name='髋骨.stl') OR (sort_order=1 AND file_name='股骨.stl')
                           OR (sort_order=2 AND file_name='胫骨.stl'))
                    ORDER BY sort_order
                    """, Long.class, pieceId, id));
        }
        jdbc.update("INSERT INTO device(id,device_id) VALUES (?,?)", id, "IT-" + id + "-937");
        numbers.generateFormalNumbers(cardId, id, 1);
        var productNos = jdbc.queryForList("SELECT product_no FROM production_product WHERE production_record_id=? ORDER BY id", String.class, cardId);
        assertTrue(productNos.stream().allMatch(no -> no != null && no.length() == 14));
        assertEquals(2, Set.copyOf(productNos).size());
        jdbc.update("UPDATE production_product SET status='in_process',weight=12.50 WHERE id=?", pieceIds.get(0));
        jdbc.update("UPDATE production_product SET status='in_process',weight=16.75 WHERE id=?", pieceIds.get(1));
        var query = new ProductLedgerExportDTO();
        query.setOrderCode("IT-" + id);
        assertEquals(0L, products.countProductLedgerData(query));
        assertTrue(products.listProductLedgerData(query).isEmpty());
        query.setOrderCode(String.valueOf(id));
        long count = products.countProductLedgerData(query);
        assertEquals(2L, count);
        var rows = products.listProductLedgerData(query);
        byte[] bytes = new ProductLedgerExcelBuilder().build(rows, count);
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var sheet = workbook.getSheetAt(0);
            assertEquals(6, sheet.getLastRowNum());
            var exportedNumbers = new HashSet<String>();
            for (int top : List.of(1, 4)) {
                var row = sheet.getRow(top);
                String productNo = row.getCell(3).getStringCellValue();
                exportedNumbers.add(productNo);
                assertEquals("髋骨", row.getCell(4).getStringCellValue());
                assertEquals("股骨", sheet.getRow(top + 1).getCell(4).getStringCellValue());
                assertEquals("胫骨", sheet.getRow(top + 2).getCell(4).getStringCellValue());
                assertEquals(productNos.get(0).equals(productNo) ? 12.50 : 16.75, row.getCell(9).getNumericCellValue());
                assertEquals(1, row.getCell(11).getNumericCellValue());
                assertTrue(sheet.getMergedRegions().stream().anyMatch(r -> r.getFirstColumn() == 3
                        && r.getLastColumn() == 3 && r.getFirstRow() == top && r.getLastRow() == top + 2));
            }
            assertEquals(Set.copyOf(productNos), exportedNumbers);
        }
    }

    @Test
    void missingAndConflictingSourcesPreventTheWholeHandoff() {
        insertMedical(id);
        insertApplication(id + 1, 1);
        var event = new DesignCompletedEvent(this, id, List.of(id, id + 1));
        jdbc.update("UPDATE design_processing_application SET is_deleted=1 WHERE id=?", id + 1);
        assertTrue(assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event))
                .getMessage().contains("缺少生产资料"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM production_record WHERE order_id=?", Integer.class, id));

        jdbc.update("UPDATE design_processing_application SET is_deleted=0, status='DRAFT' WHERE id=?", id + 1);
        jdbc.update("INSERT INTO design_product(id,order_id,package_id,product_id,product_name,spec_id,product_category) VALUES (?,?,?,?,'器械',1,'17.1')",
                id + 1, id, id + 1, id + 1);
        assertTrue(assertThrows(BusinessException.class, () -> listener.onDesignCompleted(event))
                .getMessage().contains("来源冲突"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM production_record WHERE order_id=?", Integer.class, id));
    }

    @Test
    void replayOfIssuedLegacyNonMedicalPackagePreservesItsOriginalCard() {
        insertMedical(id);
        jdbc.update("INSERT INTO production_record(record_no,order_type,design_package_id,design_package_code,production_batch_no,product_id,order_id,status) VALUES (?,2,?,?,?,?,?,2030)",
                "legacy-" + id, id, "PK-" + id, "261125", id, id);
        var original = jdbc.queryForObject("SELECT id FROM production_record WHERE order_id=?", Long.class, id);
        jdbc.update("INSERT INTO production_product(production_record_id,print_file_id,status) VALUES (?,?,'PENDING')", original, id);
        jdbc.update("UPDATE production_record SET total_product_count=1 WHERE id=?", original);
        listener.onDesignCompleted(new DesignCompletedEvent(this, id, List.of(id)));
        assertEquals(List.of(original), jdbc.queryForList("SELECT id FROM production_record WHERE order_id=?", Long.class, id));
        assertEquals(List.of(id), jdbc.queryForList("SELECT print_file_id FROM production_product WHERE production_record_id=?", Long.class, original));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void warehousePagesResolveUdiForEachPackageOfAMedicalOrder(int orderUdi) {
        jdbc.update("UPDATE order_main SET order_type=1, provide_udi=? WHERE id=?", orderUdi, id);
        insertMedical(id);
        insertApplication(id + 1, 2);
        listener.onDesignCompleted(new DesignCompletedEvent(this, id, List.of(id, id + 1)));

        String medicalCard = jdbc.queryForObject("SELECT record_no FROM production_record WHERE order_id=? AND design_package_id=?",
                String.class, id, id);
        var cardQuery = new ListWarehouseDTO();
        cardQuery.setKeyword("IT-" + id);
        assertTrue(records.listWarehouse(new Page<>(1, 10), cardQuery).getRecords().isEmpty());
        cardQuery.setKeyword(String.valueOf(id));
        var cards = records.listWarehouse(new Page<>(1, 10), cardQuery).getRecords();
        assertEquals(2, cards.size());
        for (var card : cards) {
            assertEquals(String.valueOf(id), card.getOrderNo());
            assertEquals(id + (medicalCard.equals(card.getRecordNo()) ? "-1" : "-2"), card.getDesignPackageCode());
            assertEquals(medicalCard.equals(card.getRecordNo()) ? orderUdi : 0, card.getProvideUdi());
        }

        var productQuery = new ListWarehouseProductDTO();
        productQuery.setKeyword("IT-" + id);
        assertTrue(records.listWarehouseProducts(new Page<>(1, 10), productQuery).getRecords().isEmpty());
        productQuery.setKeyword(String.valueOf(id));
        var products = records.listWarehouseProducts(new Page<>(1, 10), productQuery).getRecords();
        assertEquals(3, products.size());
        for (var product : products) {
            assertEquals(String.valueOf(id), product.getOrderNo());
            assertEquals(medicalCard.equals(product.getRecordNo()) ? orderUdi : 0, product.getProvideUdi());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void mixedHandoffReplayKeepsTheSameCardsPiecesAndPerCardProcesses(int parentType) {
        jdbc.update("UPDATE order_main SET order_type=? WHERE id=?", parentType, id);
        insertMedical(id);
        insertApplication(id + 1, 2);
        var event = new DesignCompletedEvent(this, id, List.of(id, id + 1));
        listener.onDesignCompleted(event);
        List<Long> cardIds = jdbc.queryForList("SELECT id FROM production_record WHERE order_id=? ORDER BY design_package_id", Long.class, id);
        listener.onDesignCompleted(event);
        assertEquals(cardIds, jdbc.queryForList("SELECT id FROM production_record WHERE order_id=? ORDER BY design_package_id", Long.class, id));
        assertEquals(2, cardIds.size());
        assertEquals(List.of(1, 2), jdbc.queryForList("SELECT order_type FROM production_record WHERE order_id=? ORDER BY design_package_id", Integer.class, id));
        assertEquals(List.of("print","wash","cure","clean_dry","pack"), processes(cardIds.get(0)));
        assertEquals(List.of("print","pack"), processes(cardIds.get(1)));
        assertEquals(List.of(id), jdbc.queryForList("SELECT print_file_id FROM production_product WHERE production_record_id=? AND processing_item_id IS NULL", Long.class, cardIds.get(0)));
        assertEquals(List.of(id+1,id+1), jdbc.queryForList("SELECT print_file_id FROM production_product WHERE production_record_id=? AND processing_item_id=?", Long.class, cardIds.get(1), id+1));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentFirstDocumentsRespectCommitAndRollback(boolean rollBackMedical) throws Exception {
        jdbc.update("UPDATE order_main SET order_type=1 WHERE id=?", id);
        jdbc.update("INSERT INTO design_package(id,order_id,order_code,package_code,package_seq,file_id) VALUES (?,?,?,?,1,'archive')",
                id, id, "IT-" + id, "PK-" + id);
        var pkg = packages.selectById(id);
        jdbc.update("INSERT INTO sys_org(id,org_name,org_code,org_type,qualification_type) VALUES (?,?,?,'1.1',1)",
                id, "IT-医疗机构-" + id, "IT-" + id);
        var guard = new PackageProductionQualifications(organizations, packages, org.mockito.Mockito.mock());
        var tx = new TransactionTemplate(transactions);
        var medicalInserted = new CountDownLatch(1);
        var processingStarted = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var medical = workers.submit(() -> tx.executeWithoutResult(status -> {
                guard.requireBranchAllowed(orders.selectByIdForUpdate(id), pkg, 1);
                jdbc.update("INSERT INTO design_product(id,order_id,package_id,product_id,product_name,spec_id) VALUES (?,?,?,?,'器械',1)",
                        id, id, id, id);
                medicalInserted.countDown();
                awaitWorker(processingStarted);
                if (rollBackMedical) status.setRollbackOnly();
            }));
            var processing = workers.submit(() -> {
                awaitWorker(medicalInserted);
                return tx.execute(status -> {
                    processingStarted.countDown();
                    var order = orders.selectByIdForUpdate(id);
                    try {
                        guard.requireBranchAllowed(order, pkg, 2);
                    } catch (BusinessException conflict) {
                        assertTrue(conflict.getMessage().contains("另一类"));
                        return false;
                    }
                    jdbc.update("INSERT INTO design_processing_application(order_id,package_id,revision,status,header_snapshot) VALUES (?,?,1,'DRAFT',JSON_OBJECT())",
                            id, id);
                    return true;
                });
            });
            medical.get(20, TimeUnit.SECONDS);
            assertEquals(rollBackMedical, processing.get(20, TimeUnit.SECONDS));
        }
        assertEquals(rollBackMedical ? 2 : 1, packages.selectAssociatedType(id, id));
        assertEquals(rollBackMedical ? 0 : 1, jdbc.queryForObject("SELECT COUNT(*) FROM design_product WHERE package_id=?", Integer.class, id));
        assertEquals(rollBackMedical ? 1 : 0, jdbc.queryForObject("SELECT COUNT(*) FROM design_processing_application WHERE package_id=?", Integer.class, id));
    }

    private static void awaitWorker(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private List<String> processes(Long cardId) {
        return jdbc.queryForList("SELECT process_type FROM production_process WHERE production_record_id=? ORDER BY process_order", String.class, cardId);
    }

    @Test
    void concurrentDeliveriesCommitExactlyOneCard() throws Exception {
        insertApplication(id, 2);
        insertMedical(id + 1);
        var event = new DesignCompletedEvent(this, id, List.of(id, id + 1));
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Void> task = () -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                listener.onDesignCompleted(event);
                return null;
            };
            var first = workers.submit(task);
            var second = workers.submit(task);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM production_record WHERE processing_application_id=?", Integer.class, id));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM production_record WHERE design_package_id=? AND product_id=?", Integer.class, id + 1, id + 1));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM production_product WHERE processing_item_id=?", Integer.class, id));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM production_process p JOIN production_record r ON r.id=p.production_record_id WHERE r.processing_application_id=?", Integer.class, id));
        assertThrows(org.springframework.dao.DuplicateKeyException.class, () -> jdbc.update(
                "INSERT INTO production_record(record_no,order_type,design_package_id,design_package_code,production_batch_no,processing_application_id,order_id,status) VALUES (?,2,?,?,?,?,?,2030)",
                "duplicate-" + id, id, "pkg", "261125", id, id));
    }

    @Test
    void manualWorkbookRemainsArchivedAndProductionUsesSavedProductRows() {
        insertApplication(id, 2);
        long manualId = id + 100;
        jdbc.update("INSERT INTO design_processing_application_document(id,application_id,revision,file_id,template_version,source,generated_at) "
                + "VALUES (?,?,2,'manual-file','MANUAL','MANUAL',NOW())", manualId, id);
        jdbc.update("UPDATE design_processing_application SET revision=2, archived_document_id=? WHERE id=?", manualId, id);
        jdbc.update("UPDATE design_processing_application_item SET product_name='产品甲', spec_name='规格乙', color_name='白色' WHERE id=?", id);

        listener.onDesignCompleted(new DesignCompletedEvent(this, id, List.of(id)));

        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM production_product WHERE processing_item_id=? "
                + "AND product_name='产品甲' AND spec_name='规格乙' AND color_name='白色' AND print_file_id=?", Integer.class, id, id));
        assertEquals("manual-file", jdbc.queryForObject("SELECT d.file_id FROM design_processing_application a "
                + "JOIN design_processing_application_document d ON d.id=a.archived_document_id WHERE a.id=?", String.class, id));
    }

    private void insertMedical(long packageId) {
        jdbc.update("INSERT INTO design_package(id,order_id,order_code,package_code,package_seq,file_id) VALUES (?,?,?,?,?,?)",
                packageId, id, "IT-" + id, "PK-" + packageId, (int) (packageId - id + 1), "medical-zip");
        jdbc.update("INSERT INTO design_product(id,order_id,package_id,product_id,product_name,spec_id,product_category) VALUES (?,?,?,?,'器械',1,'17.1')",
                packageId, id, packageId, packageId);
        jdbc.update("INSERT INTO design_product_file(design_product_id,package_file_id,package_file_name) VALUES (?,?,'medical.stl')",
                packageId, packageId);
    }

    private void insertApplication(long packageId, int quantity) {
        insertArchivedApplication(jdbc, id, packageId, quantity);
    }

    public static void insertArchivedApplication(JdbcTemplate jdbc, long id, long packageId, int quantity) {
        jdbc.update("INSERT INTO design_package(id,order_id,order_code,package_code,package_seq,file_id) VALUES (?,?,?,?,?,?)",
                packageId, id, "IT-" + id, "PK-" + packageId, (int) (packageId - id + 1), "synthetic-file");
        jdbc.update("INSERT INTO design_processing_application(id,order_id,package_id,revision,status,archived_document_id,header_snapshot,delivery_time) VALUES (?,?,?,1,'ARCHIVED',?,JSON_OBJECT(),NOW())",
                packageId, id, packageId, packageId);
        jdbc.update("INSERT INTO design_processing_application_document(id,application_id,revision,file_id,template_version,generated_at) VALUES (?,?,1,'test-file','v1',NOW())", packageId, packageId);
        jdbc.update("INSERT INTO design_processing_application_item(id,application_id,sort_order,package_file_id,file_name,material_name,quantity) VALUES (?,?,0,?,'model.stl','resin',?)",
                packageId, packageId, packageId, quantity);
    }

    @TestConfiguration
    @EnableTransactionManagement
    @MapperScan(basePackageClasses = {OrderMainMapper.class, OrgMapper.class, ProcessingApplicationMapper.class, ProductionRecordMapper.class,
            ProductionProcessMapper.class, ProductionProductMapper.class, DeviceMapper.class})
    public static class Config {
        @Bean DataSource dataSource() {
            return new DriverManagerDataSource(System.getenv("YGB_PRODUCTION_IT_URL"),
                    System.getenv().getOrDefault("YGB_PRODUCTION_IT_USER", "root"),
                    System.getenv().getOrDefault("YGB_PRODUCTION_IT_PASSWORD", ""));
        }
        @Bean SqlSessionFactory sqlSessionFactory(DataSource dataSource) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            factory.setPlugins(new MybatisPlusConfig().mybatisPlusInterceptor());
            factory.setGlobalConfig(new GlobalConfig().setDbConfig(new GlobalConfig.DbConfig().setIdType(IdType.AUTO))
                    .setMetaObjectHandler(new MybatisPlusConfig().metaObjectHandler()));
            return factory.getObject();
        }
        @Bean PlatformTransactionManager transactionManager(DataSource source) { return new DataSourceTransactionManager(source); }
        @Bean JdbcTemplate jdbc(DataSource source) { return new JdbcTemplate(source); }
        @Bean IProductNumberService productNumbers(ProductionRecordMapper cards, ProductionProductMapper pieces,
                DesignProductMapper designs, DeviceMapper devices) {
            return new ProductNumberServiceImpl(cards, pieces, designs, devices);
        }
        @Bean DesignCompletedListener listener(OrderMainMapper orders, DesignPackageMapper packages,
                DesignProductMapper designs, DesignProductFileMapper files,
                ProcessingApplicationMapper apps, ProcessingApplicationItemMapper items, ProcessingApplicationDocumentMapper docs,
                ProductionRecordMapper cards, ProductionProductMapper pieces, ProductionProductModelMapper models,
                ProductionProcessMapper processes,
                ApplicationEventPublisher events) {
            var codes = mock(CodeGeneratorService.class);
            when(codes.generate(anyString())).thenAnswer(call -> UUID.randomUUID().toString());
            return new DesignCompletedListener(orders, packages, designs,
                    files, mock(ProductMapper.class), apps, items, docs,
                    cards, pieces, models, processes, codes, events);
        }
    }
}
