package com.yigongbao.module.production.record.service.impl;

import com.yigongbao.common.service.PrinterRecordUsageChecker;
import com.yigongbao.flow.facade.FlowFacade;
import com.yigongbao.flow.service.FlowOrderService;
import com.yigongbao.flow.service.FlowStatusColorResolver;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.hospitalDept.service.HospitalDeptService;
import com.yigongbao.module.basic.rebuildProject.service.RebuildProjectService;
import com.yigongbao.module.design.helper.PackageProductionQualifications;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.design.service.DesignPackageFileService;
import com.yigongbao.module.design.service.DesignPackageService;
import com.yigongbao.module.design.service.DesignScreenshotService;
import com.yigongbao.module.design.service.impl.DesignScreenshotServiceImpl;
import com.yigongbao.module.order.convert.OrderDiffCalculator;
import com.yigongbao.module.order.dto.apply.AuditApplyDTO;
import com.yigongbao.module.order.dto.modify.OrderModifyFullDTO;
import com.yigongbao.module.order.helper.OrderQueryHelper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.order.service.OrderCancelApplyService;
import com.yigongbao.module.order.service.OrderModifyApplyService;
import com.yigongbao.module.order.service.OrderPrintCancellationService;
import com.yigongbao.module.order.service.impl.OrderModifyApplyServiceImpl;
import com.yigongbao.module.order.service.impl.OrderModifyFullServiceImpl;
import com.yigongbao.module.order.utils.OrderModifyTimeWindowChecker;
import com.yigongbao.module.order.validator.OrderDataScopeChecker;
import com.yigongbao.module.order.validator.OrderDataValidator;
import com.yigongbao.module.production.device.service.IDeviceUsageCounterService;
import com.yigongbao.module.production.helper.FlowCardExcelBuilder;
import com.yigongbao.module.production.helper.ProductLedgerExcelBuilder;
import com.yigongbao.module.production.listener.DesignCompletedListener;
import com.yigongbao.module.production.listener.ProcessingApplicationCardMySqlTest;
import com.yigongbao.module.production.record.service.IProductionRecordService;
import com.yigongbao.module.production.record.service.PrinterAvailabilityService;
import com.yigongbao.module.production.transfer.mapper.ProductionProcessTransferMapper;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.dict.service.DictService;
import com.yigongbao.module.system.doctor.service.DoctorService;
import com.yigongbao.module.system.org.service.OrgService;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.mapper.UserMapper;
import com.yigongbao.module.system.user.service.UserHospitalService;
import com.yigongbao.module.system.user.service.UserService;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.event.DesignCompletedEvent;
import com.yigongbao.common.event.NotificationRemarkUpdateEvent;
import com.yigongbao.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig({ProcessingApplicationCardMySqlTest.Config.class, PrintCancellationConcurrencyMySqlTest.Config.class})
@EnabledIfEnvironmentVariable(named = "YGB_PRODUCTION_IT_URL", matches = "jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/ygb_production_it_[A-Za-z0-9_]+")
@MockBean(classes = {FlowFacade.class, FlowOrderService.class, FlowCardExcelBuilder.class, ProductLedgerExcelBuilder.class,
        PrinterRecordUsageChecker.class, PrinterAvailabilityService.class, FlowStatusColorResolver.class,
        OrderQueryHelper.class, OrderDataValidator.class, OrderDataScopeChecker.class, OrgService.class,
        HospitalDeptService.class, DoctorService.class, DictService.class, RebuildProjectService.class,
        OrderCancelApplyService.class, OrderModifyTimeWindowChecker.class, ConfigService.class, IDeviceUsageCounterService.class,
        CodeGeneratorService.class, FileService.class, UserHospitalService.class, UserService.class, UserMapper.class,
        DesignPackageFileService.class, DesignPackageService.class})
class PrintCancellationConcurrencyMySqlTest {
    @TestConfiguration
    @MapperScan(basePackageClasses = ProductionProcessTransferMapper.class)
    @Import({OrderModifyApplyServiceImpl.class, OrderModifyFullServiceImpl.class, OrderDiffCalculator.class,
            ProductionPrintCancellationService.class, ProductionRecordServiceImpl.class,
            DesignScreenshotServiceImpl.class, PackageProductionQualifications.class})
    static class Config {
        @Bean ObjectMapper json() { return new ObjectMapper().findAndRegisterModules(); }
        @Bean AuditFailure auditFailure() { return new AuditFailure(); }
    }

    static class AuditFailure {
        boolean enabled;
        @EventListener public void afterAudit(NotificationRemarkUpdateEvent event) {
            if (enabled) throw new IllegalStateException("审核结果写入失败");
        }
    }

    @Autowired OrderModifyApplyService applies;
    @Autowired OrderPrintCancellationService cancellation;
    @Autowired IProductionRecordService cards;
    @Autowired DesignScreenshotService screenshots;
    @Autowired OrderMainMapper orders;
    @Autowired DesignPackageMapper packages;
    @Autowired com.yigongbao.module.design.mapper.ProcessingApplicationMapper applications;
    @Autowired com.yigongbao.module.production.product.mapper.ProductionProductModelMapper models;
    @Autowired com.yigongbao.module.production.product.mapper.ProductionProductMapper products;
    @Autowired UserMapper userMapper;
    @Autowired UserService users;
    @Autowired FileService files;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;
    @Autowired DesignCompletedListener handoff;
    @Autowired AuditFailure failure;
    private long orderId;
    private TransactionTemplate tx;

    @BeforeEach
    void setup() {
        orderId = ThreadLocalRandom.current().nextLong(100000000000L, 900000000000L);
        when(files.generateDownloadUrl(eq("/test.zip"), anyString())).thenReturn("/signed-test.zip");
        tx = new TransactionTemplate(txManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        jdbc.update("""
                INSERT INTO order_main(id,order_code,public_order_code,order_type,business_type,
                    org_id,designer_id,phase,status,needs_physical_delivery,version,design_submit_time)
                VALUES (?,?,?,1,'11.2',?,11,20,2030,1,4,'2026-11-30 09:30:00')
                """, orderId, "IT-" + orderId, String.valueOf(orderId), orderId);
        for (var user : List.of(user(11,"designer"), user(12,"designer-manager"), user(13,"production-worker"))) {
            when(users.getById(user.getId())).thenReturn(user);
            when(userMapper.selectById(user.getId())).thenReturn(user);
        }
    }

    private static UserEntity user(long id, String role) {
        var user = new UserEntity();
        user.setId(id);
        user.setRoleCode(role);
        user.setRealName(role);
        user.setCenterId(88L);
        user.setCenterName("测试中心");
        return user;
    }

    private <T> T asUser(long id, Supplier<T> operation) {
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(id);
            var session = mock(SaSession.class);
            when(session.get("permissions")).thenReturn(List.of("manufacture:View","manufacture:Download"));
            stp.when(StpUtil::getSession).thenReturn(session);
            return operation.get();
        }
    }

    private Long submit() {
        var dto = new OrderModifyFullDTO();
        dto.setNeedsPhysicalDelivery(0);
        return asUser(11, () -> applies.submitApply(orderId, dto));
    }

    private void audit(long applyId, int result, List<String> ids) {
        var dto = new AuditApplyDTO();
        dto.setResult(result);
        dto.setConfirmedRecordIds(ids);
        dto.setRemark("测试审批");
        asUser(12, () -> { applies.auditApply(applyId, dto); return null; });
    }

    private String claim(long card) {
        return asUser(13, () -> cards.downloadDataPackage(card));
    }

    private void preparePackage(long id) {
        jdbc.update("""
                INSERT INTO design_package(id,order_id,order_code,package_code,package_seq,file_id,file_url,file_name)
                VALUES (?,?,?,?,?,'zip','/test.zip','test.zip')
                """, id, orderId, "IT-" + orderId, "PK-" + id, id - orderId + 1);
        jdbc.update("INSERT INTO design_product(id,order_id,package_id,product_id,product_name,spec_id,product_category) VALUES (?,?,?,?,'模型',1,'17.1')",
                id, orderId, id, id);
        jdbc.update("INSERT INTO design_product_file(design_product_id,package_file_id,package_file_name) VALUES (?,?,'model.stl')",id,id);
    }

    private Long dispatch(long pkg) {
        handoff.onDesignCompleted(new DesignCompletedEvent(this, orderId, List.of(pkg)));
        return jdbc.queryForObject("SELECT id FROM production_record WHERE order_id=? AND design_package_id=? AND is_deleted=0",
                Long.class, orderId, pkg);
    }

    /** 两线程各自提交。等待方预先建立 RR 快照，再调用业务入口竞争同一主单锁。 */
    private <T,U> U interleave(Supplier<T> owner, Supplier<U> waiter) throws Exception {
        var held = new CountDownLatch(1);
        var snapshot = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> tx.execute(status -> {
                assertNotNull(orders.selectByIdForUpdate(orderId));
                held.countDown();
                await(snapshot);
                return owner.get();
            }));
            var second = pool.submit(() -> {
                await(held);
                return tx.execute(status -> {
                    jdbc.queryForObject("SELECT version FROM order_main WHERE id=?", Integer.class, orderId);
                    snapshot.countDown();
                    return waiter.get();
                });
            });
            first.get(20, TimeUnit.SECONDS);
            try {
                return second.get(20, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                if (e.getCause() instanceof BusinessException business) throw business;
                throw e;
            }
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("事务同步超时");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    void submissionWinningPreventsClaimEvenWithOldSnapshot() {
        preparePackage(orderId);
        long card = dispatch(orderId);
        var error = assertThrows(BusinessException.class, () -> interleave(this::submit, () -> claim(card)));
        assertTrue(error.getMessage().contains("暂停"), error.getMessage());
        assertEquals(2030, scalar("SELECT status FROM production_record WHERE id=?",card));
        assertEquals(1, scalar("SELECT COUNT(*) FROM order_modification_apply WHERE order_id=? AND status=1",orderId));
    }

    @Test
    void claimWinningBlocksSubmissionAcrossEveryBatch() {
        preparePackage(orderId);
        long card = dispatch(orderId);
        var error = assertThrows(BusinessException.class, () -> interleave(() -> claim(card), this::submit));
        assertTrue(error.getMessage().contains("已被认领"), error.getMessage());
        assertEquals(3010, scalar("SELECT status FROM production_record WHERE id=?",card));
        assertEquals(0, scalar("SELECT COUNT(*) FROM order_modification_apply WHERE order_id=?",orderId));
    }

    @Test
    void newCardsPauseAndStaleApprovalRequiresFreshConfirmation() throws Exception {
        jdbc.update("UPDATE order_main SET status=2020,version=3,design_submit_time=NULL WHERE id=?", orderId);
        preparePackage(orderId);
        interleave(this::submit, () -> {
            // 复现完成设计事务的主单版本更新，随后经真实事件监听器创建该版本的卡、件和工序。
            assertNotNull(orders.selectByIdForUpdate(orderId));
            assertEquals(1, jdbc.update("""
                    UPDATE order_main SET status=2030,version=4,design_submit_time='2026-11-30 09:30:00'
                    WHERE id=? AND phase=20 AND status=2020 AND version=3
                    """, orderId));
            return dispatch(orderId);
        });
        long apply = jdbc.queryForObject("SELECT id FROM order_modification_apply WHERE order_id=?", Long.class, orderId);
        long card = jdbc.queryForObject("SELECT id FROM production_record WHERE order_id=?",Long.class,orderId);
        preparePackage(orderId + 1); // 有设计资料但未建卡，也应在批准时冻结
        var detail = asUser(13, () -> cards.getRecordDetail(card));
        assertTrue(detail.isClaimPausedByPrintCancellation());
        assertNull(detail.getDataPackageFile().getFileUrl());
        assertNull(detail.getDataPackageFile().getDownloadUrl());
        var page = new com.yigongbao.module.production.record.dto.ProductionRecordPageDTO();
        page.setKeyword("PK-" + orderId);
        assertTrue(asUser(13, () -> cards.pageRecords(page)).getRecords().isEmpty());
        page.setKeyword(orderId + "-1");
        assertTrue(asUser(13, () -> cards.pageRecords(page)).getRecords().getFirst().isClaimPausedByPrintCancellation());
        assertThrows(BusinessException.class, () -> claim(card));
        assertThrows(BusinessException.class, () -> audit(apply,1,List.of()));
        int pieceCount = scalar("SELECT COUNT(*) FROM production_product WHERE production_record_id=?",card);
        int stepCount = scalar("SELECT COUNT(*) FROM production_process WHERE production_record_id=?",card);
        assertTrue(pieceCount > 0 && stepCount > 0);

        failure.enabled = true;
        try {
            assertThrows(IllegalStateException.class, () -> audit(apply,1,List.of(String.valueOf(card))));
        } finally {
            failure.enabled = false;
        }
        checkApprovalState(apply,card,0,pieceCount,stepCount);
        audit(apply,1,List.of(String.valueOf(card)));
        checkApprovalState(apply,card,1,pieceCount,stepCount);
        var result = asUser(12, () -> applies.getApplyDetail(apply)).getDiff().getPrintCancellation().getExecuted();
        assertEquals(List.of(String.valueOf(orderId),String.valueOf(orderId + 1)),result.getProtectedPackageIds());
        assertEquals(pieceCount,result.getPieceCount());
        assertEquals(stepCount,result.getProcessCount());
        assertEquals(String.valueOf(card),result.getCards().getFirst().getId());
        assertThrows(BusinessException.class, () -> claim(card));
        assertThrows(BusinessException.class, () -> asUser(13, () -> cards.getRecordDetail(card)));
        assertThrows(BusinessException.class, () -> asUser(13, () -> cards.getByRecordNo(detail.getRecordNo())));
        assertTrue(asUser(13, () -> cards.pageRecords(page)).getRecords().isEmpty());
        assertTrue(models.listFilesForRecord(card).isEmpty());
        var ledger = new com.yigongbao.module.production.record.dto.ProductLedgerExportDTO();
        ledger.setOrderCode("IT-" + orderId);
        assertEquals(0, products.countProductLedgerData(ledger));
        assertTrue(products.listProductLedgerData(ledger).isEmpty());
        assertThrows(BusinessException.class, () -> audit(apply,1,List.of(String.valueOf(card))));
        handoff.onDesignCompleted(new DesignCompletedEvent(this, orderId, List.of(orderId)));
        assertEquals(0,scalar("SELECT COUNT(*) FROM production_record WHERE order_id=? AND is_deleted=0",orderId));
    }

    private void checkApprovalState(long apply, long card, int deleted, int pieces, int steps) {
        assertEquals(deleted,scalar("SELECT is_deleted FROM production_record WHERE id=?",card));
        assertEquals(pieces,scalar("SELECT COUNT(*) FROM production_product WHERE production_record_id=? AND is_deleted=? AND status='pending'",card,deleted));
        assertEquals(steps,scalar("SELECT COUNT(*) FROM production_process WHERE production_record_id=? AND is_deleted=? AND status='pending'",card,deleted));
        assertEquals(deleted+1,scalar("SELECT status FROM order_modification_apply WHERE id=?",apply));
        assertEquals(deleted,scalar("SELECT COUNT(*) FROM order_modification_log WHERE apply_id=?",apply));
        assertEquals(deleted,scalar("SELECT JSON_CONTAINS_PATH(modification_diff,'one','$.printCancellation.executed') FROM order_modification_apply WHERE id=?",apply));
        assertEquals(1,scalar("SELECT COUNT(*) FROM order_main WHERE id=? AND phase=20 AND status=2030 AND needs_physical_delivery=? AND version=? AND design_submit_time='2026-11-30 09:30:00'",orderId,1-deleted,4+deleted));
    }

    @Test
    void nonMedicalOrderCancelsProcessingCardAndRetainsArchivedApplication() {
        jdbc.update("UPDATE order_main SET order_type=2 WHERE id=?", orderId);
        ProcessingApplicationCardMySqlTest.insertArchivedApplication(jdbc, orderId, orderId, 2);
        long card = dispatch(orderId);
        assertEquals(1, scalar("SELECT COUNT(*) FROM production_record WHERE id=? AND order_type=2 AND processing_application_id=?", card, orderId));
        long apply = submit();
        assertTrue(assertThrows(BusinessException.class, () -> claim(card)).getMessage().contains("暂停"));
        audit(apply, 1, List.of(String.valueOf(card)));
        checkApprovalState(apply, card, 1, 2, 2);
        assertEquals(1, scalar("""
                SELECT COUNT(*) FROM design_processing_application a JOIN design_processing_application_document d
                  ON a.archived_document_id=d.id AND d.application_id=a.id AND d.revision=a.revision
                WHERE a.order_id=? AND a.package_id=? AND a.status='ARCHIVED' AND a.is_deleted=0
                  AND d.is_deleted=0 AND d.file_id='test-file'
                """, orderId, orderId));
    }

    @Test
    void legacyNonMedicalCardWithoutApplicationKeepsHistoricalRouteAndBlocksRestart() {
        jdbc.update("UPDATE order_main SET order_type=2 WHERE id=?", orderId);
        jdbc.update("INSERT INTO design_package(id,order_id,order_code,package_code,package_seq,file_id) VALUES (?,?,?,?,1,'zip')",
                orderId, orderId, "IT-" + orderId, "PK-" + orderId);
        jdbc.update("""
                INSERT INTO production_record(record_no,order_id,order_type,design_package_id,design_package_code,
                                              product_id,production_batch_no,total_product_count,status)
                VALUES (?,?,2,?,?,?,'legacy',1,2030)
                """, "LEG-" + orderId, orderId, orderId, "PK-" + orderId, orderId);
        var card = jdbc.queryForObject("SELECT id FROM production_record WHERE order_id=?", Long.class, orderId);
        jdbc.update("INSERT INTO production_product(production_record_id,print_file_id,status) VALUES (?,?,'pending')",card,orderId);
        jdbc.update("INSERT INTO production_process(production_record_id,process_type,process_name,process_order,status) VALUES (?,'print','打印',1,'pending')",card);
        long apply = submit();
        audit(apply, 1, List.of(String.valueOf(card)));
        assertNull(packages.selectAssociations(List.of(orderId)).getFirst().branch());
        assertEquals(2, packages.selectHistoricalAssociations(List.of(orderId)).getFirst().branch());
        assertEquals(List.of(orderId), applications.ordersWithItemsForPackages(List.of(orderId), List.of(orderId)));
        var restart = new OrderModifyFullDTO();
        restart.setNeedsPhysicalDelivery(1);
        assertTrue(assertThrows(BusinessException.class, () -> asUser(11, () -> applies.submitApply(orderId, restart)))
                .getMessage().contains("已有生产资料"));
        assertEquals(0, scalar("SELECT needs_physical_delivery FROM order_main WHERE id=?", orderId));
    }

    @Test
    void zeroCardLegacyProductsKeepOriginalNonMedicalTypeUnlessMedicalDocumentsExist() {
        jdbc.update("UPDATE order_main SET order_type=2,status=2020 WHERE id=?", orderId);
        long medicalPackage = orderId + 1;
        long draftPackage = orderId + 2;
        preparePackage(orderId);
        preparePackage(medicalPackage);
        preparePackage(draftPackage);
        jdbc.update("""
                INSERT INTO design_processing_application(order_id,package_id,revision,status,header_snapshot)
                VALUES (?,?,1,'DRAFT','{}')
                """, orderId, draftPackage);
        jdbc.update("INSERT INTO design_instruction(order_id,package_id,instruction_code) VALUES (?,?,?)",
                orderId, medicalPackage, "IT-ZL-" + orderId);
        var packageIds = List.of(orderId, medicalPackage);
        long apply = submit();
        audit(apply, 1, List.of());
        assertEquals(0, scalar("SELECT COUNT(*) FROM production_record WHERE order_id=?", orderId));
        assertEquals(0, scalar("SELECT needs_physical_delivery FROM order_main WHERE id=?", orderId));
        assertEquals(2, asUser(12, () -> applies.getApplyDetail(apply)).getDiff()
                .getPrintCancellation().getExecuted().getOriginalOrderType());
        var expected = java.util.Map.of(orderId, 2, medicalPackage, 1);
        assertEquals(expected, historicalRoutes(packageIds));
        assertEquals(List.of(orderId), applications.ordersWithItemsForPackages(List.of(orderId), List.of(orderId)));
        assertTrue(applications.ordersWithItemsForPackages(List.of(orderId), List.of()).isEmpty());
        assertTrue(applications.ordersWithItemsForPackages(List.of(draftPackage), List.of(draftPackage)).isEmpty());
        // 无实体生产的普通订单类型变更不应重写已经批准的历史包路线。
        var changeType = new OrderModifyFullDTO();
        changeType.setOrderType(1);
        long typeApply = asUser(11, () -> applies.submitApply(orderId, changeType));
        audit(typeApply, 1, null);
        assertEquals(1, scalar("SELECT order_type FROM order_main WHERE id=?", orderId));
        assertEquals(expected, historicalRoutes(packageIds));
    }

    private java.util.Map<Long, Integer> historicalRoutes(List<Long> packageIds) {
        return packages.selectHistoricalAssociations(packageIds).stream().collect(java.util.stream.Collectors.toMap(
                DesignPackageMapper.Association::packageId, DesignPackageMapper.Association::branch));
    }

    @Test
    void zeroCardApprovalFreezesOnlyExistingProductionSources() {
        preparePackage(orderId);
        long apply = submit();
        audit(apply,1,List.of());
        var executed = asUser(12, () -> applies.getApplyDetail(apply)).getDiff().getPrintCancellation().getExecuted();
        assertTrue(executed.getCards().isEmpty());
        assertEquals(List.of(String.valueOf(orderId)),executed.getProtectedPackageIds());
        assertEquals(0,scalar("SELECT needs_physical_delivery FROM order_main WHERE id=?",orderId));
    }

    @Test
    void approvalBeforeScreenshotSaveFreezesPackageWithoutDeadlock() throws Exception {
        preparePackage(orderId);
        long apply = submit();
        var orderLocked = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var approval = pool.submit(() -> tx.executeWithoutResult(status -> {
                assertNotNull(orders.selectByIdForUpdate(orderId));
                orderLocked.countDown();
                awaitScreenshotWaitingForOrder();
                audit(apply, 1, List.of());
            }));
            var screenshot = pool.submit(() -> {
                await(orderLocked);
                return assertThrows(BusinessException.class,
                        () -> screenshots.saveScreenshot(orderId, orderId, orderId, null));
            });
            approval.get(20, TimeUnit.SECONDS);
            assertTrue(screenshot.get(20, TimeUnit.SECONDS).getMessage().contains("历史生产资料仅可查看"));
        }
        assertEquals(0, scalar("SELECT needs_physical_delivery FROM order_main WHERE id=?", orderId));
        verify(files, never()).uploadFile(any(), anyString());
    }

    private void awaitScreenshotWaitingForOrder() {
        // 确认截图事务已在本订单主键上等待后再推进审批，避免靠线程延时碰撞。
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (scalar("""
                    SELECT COUNT(*) FROM performance_schema.data_lock_waits w
                    JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID=w.REQUESTING_ENGINE_LOCK_ID
                    WHERE l.OBJECT_SCHEMA=DATABASE() AND l.OBJECT_NAME='order_main'
                      AND l.INDEX_NAME='PRIMARY' AND l.LOCK_DATA=?
                    """, String.valueOf(orderId)) > 0) return;
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
        fail("截图事务未等待主单锁");
    }

    @ParameterizedTest(name = "审批跨过详情读取时隐藏下载地址，按卡号查询={0}")
    @ValueSource(booleans = {false, true})
    void approvalDuringDetailReadDoesNotExposeDeletedCardPackage(boolean scan) throws Exception {
        preparePackage(orderId);
        long card = dispatch(orderId);
        String recordNo = jdbc.queryForObject("SELECT record_no FROM production_record WHERE id=?", String.class, card);
        long apply = submit();
        var cardAlreadyRead = new CountDownLatch(1);
        var approvalCommitted = new CountDownLatch(1);
        // 两个入口均先找卡，再读取当前生产员权限。这里仅控制线程顺序，卡和申请始终读真实库。
        when(userMapper.selectById(13L)).thenAnswer(call -> {
            cardAlreadyRead.countDown();
            await(approvalCommitted);
            // 独立读取连接推进 MySQL 语句时钟，审批线程及其他测试仍使用实际数据库时间。
            jdbc.execute("SET SESSION timestamp=UNIX_TIMESTAMP()+86400");
            assertEquals(1, scalar("SELECT CURRENT_TIMESTAMP(6) >= expire_time FROM order_modification_apply WHERE id=?", apply));
            return user(13, "production-worker");
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            var read = pool.submit(() -> asUser(13, () -> scan ? cards.getByRecordNo(recordNo) : cards.getRecordDetail(card)));
            var approve = pool.submit(() -> {
                await(cardAlreadyRead);
                try {
                    audit(apply, 1, List.of(String.valueOf(card)));
                } finally {
                    approvalCommitted.countDown();
                }
            });
            approve.get(20, TimeUnit.SECONDS);
            var observed = read.get(20, TimeUnit.SECONDS);
            assertNull(observed.getDataPackageFile().getFileUrl());
            assertNull(observed.getDataPackageFile().getDownloadUrl());
            assertTrue(observed.isClaimPausedByPrintCancellation());
        }
        assertEquals(1, scalar("SELECT is_deleted FROM production_record WHERE id=?", card));
        assertThrows(BusinessException.class, () -> asUser(13, () -> scan ? cards.getByRecordNo(recordNo) : cards.getRecordDetail(card)));
    }

    @Test
    void approvalBeforeStaleClaimDoesNotReviveDeletedCard() throws Exception {
        preparePackage(orderId);
        long card = dispatch(orderId);
        long apply = submit();
        assertThrows(BusinessException.class, () -> interleave(
                () -> { audit(apply, 1, List.of(String.valueOf(card))); return true; },
                () -> claim(card)));
        assertEquals(1, scalar("SELECT is_deleted FROM production_record WHERE id=? AND producer_id IS NULL", card));
        assertEquals(2, scalar("SELECT status FROM order_modification_apply WHERE id=?", apply));
    }

    @Test
    void rejectionBeforeClaimReleasesTheCard() throws Exception {
        preparePackage(orderId);
        long card = dispatch(orderId);
        long apply = submit();
        assertEquals("/signed-test.zip",interleave(() -> { audit(apply,2,null); return true; }, () -> claim(card)));
        assertEquals(3,scalar("SELECT status FROM order_modification_apply WHERE id=?",apply));
    }

    @Test
    void expiredApplicationStopsPausingWithoutCleanup() throws Exception {
        preparePackage(orderId);
        long card = dispatch(orderId);
        long apply = submit();
        assertEquals("/signed-test.zip",interleave(() -> jdbc.update(
                "UPDATE order_modification_apply SET expire_time=CURRENT_TIMESTAMP WHERE id=?",apply), () -> claim(card)));
        assertEquals(1,scalar("SELECT status FROM order_modification_apply WHERE id=?",apply));
    }

    @Test
    void cancelledOldBatchWithWorkOrTransfersBlocksEvenWhenNewCardIsFree() {
        preparePackage(orderId);
        long old = dispatch(orderId);
        preparePackage(orderId+1);
        dispatch(orderId+1);
        jdbc.update("UPDATE production_record SET status=9010,batch_id=77,order_type=2 WHERE id=?",old);
        jdbc.update("UPDATE production_product SET status='cancelled' WHERE production_record_id=?",old);
        assertNull(cancellation.inspect(orderId).getBlockingReason());
        jdbc.update("UPDATE production_product SET warehouse_in_user_id=13 WHERE production_record_id=?",old);
        assertTrue(assertThrows(BusinessException.class,this::submit).getMessage().contains("生产件作业"));
        jdbc.update("UPDATE production_product SET warehouse_in_user_id=NULL WHERE production_record_id=?",old);
        jdbc.update("INSERT INTO production_process_transfer(production_record_id,from_process_type,to_process_type,transfer_time,scan_user_id,scan_user_name) VALUES (?,'print','clean',CURRENT_TIMESTAMP,13,'测试生产员')",old);
        assertTrue(assertThrows(BusinessException.class,this::submit).getMessage().contains("工序流转"));
        assertEquals(0,scalar("SELECT COUNT(*) FROM order_modification_apply WHERE order_id=?",orderId));
    }

    private int scalar(String sql, Object... params) {
        return jdbc.queryForObject(sql,Integer.class,params);
    }
}
