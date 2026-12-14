package com.yigongbao.module.production.record.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.session.SaSession;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.common.enums.DataScopeTypeEnum;
import com.yigongbao.module.order.helper.OrderQueryHelper;
import com.yigongbao.module.production.record.dto.ProductionRecordPageDTO;
import com.yigongbao.module.production.record.dto.ProductionRecordStatisticsQueryDTO;
import com.yigongbao.module.production.record.vo.ProductionRecordVO;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.service.PrinterRecordUsageChecker;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.flow.enums.FlowActionEnum;
import com.yigongbao.module.production.listener.ProductionProgressReconciler;
import com.yigongbao.flow.facade.FlowFacade;
import com.yigongbao.flow.service.FlowStatusColorResolver;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.device.mapper.DeviceMapper;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.mapper.DesignDrawingMapper;
import com.yigongbao.module.design.mapper.DesignInstructionMapper;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.device.service.IDeviceUsageCounterService;
import com.yigongbao.module.production.helper.FlowCardExcelBuilder;
import com.yigongbao.module.production.helper.ProductLedgerExcelBuilder;
import com.yigongbao.module.production.process.mapper.ProductionProcessMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductModelMapper;
import com.yigongbao.module.production.product.service.IProductNumberService;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import com.yigongbao.module.production.record.service.IProductionRecordService;
import com.yigongbao.module.production.record.service.PrinterAvailabilityService;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.mapper.UserMapper;
import com.yigongbao.module.system.user.service.UserHospitalService;
import com.yigongbao.module.system.user.service.UserService;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = ProductionRecordClaimTransactionTest.TestConfig.class)
class ProductionRecordClaimTransactionTest {

    @Autowired private IProductionRecordService recordService;
    @Autowired private DesignPackageMapper designPackageMapper;
    @Autowired private OrderMainMapper orderMainMapper;
    @Autowired private UserMapper userMapper;
    @Autowired private UserHospitalService userHospitalService;
    @Autowired private FlowFacade flowFacade;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private DataSource dataSource;
    @Autowired private ProductionRecordMapper recordMapper;
    @Autowired private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUp() throws Exception {
        reset(designPackageMapper, orderMainMapper, userMapper, userHospitalService, flowFacade);
        if (TableInfoHelper.getTableInfo(OrderMainEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(
                    new org.apache.ibatis.session.Configuration(), "");
            TableInfoHelper.initTableInfo(assistant, OrderMainEntity.class);
        }
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS design_package(id BIGINT PRIMARY KEY,order_id BIGINT,batch_id BIGINT,is_deleted INT)");
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS design_package_batch(id BIGINT PRIMARY KEY,order_id BIGINT,source_order_status INT,status VARCHAR(40),completed_time TIMESTAMP,is_deleted INT)");
        jdbcTemplate.update("DELETE FROM design_package");
        jdbcTemplate.update("DELETE FROM design_package_batch");
        jdbcTemplate.execute("DROP TABLE IF EXISTS production_record");
        try (var connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
        }
        jdbcTemplate.update("""
                INSERT INTO production_record
                    (id, order_id, design_package_id, status, is_deleted)
                VALUES (?, 21, ?, ?, 0)
                """, 1L, 11L, FlowStatusEnum.DESIGN_COMPLETED.getValue());
    }

    @Test
    void cardListScanAndDetailUseTheClaimingCenterEvenWhenTheOrderHasTwoCenters() {
        jdbcTemplate.update("UPDATE production_record SET order_id=21, record_no='free' WHERE id=1");
        jdbcTemplate.update("""
                INSERT INTO production_record(id,order_id,record_no,processing_center_id,status,is_deleted)
                VALUES(2,21,'A',41,3010,0),(3,21,'B',42,3010,0)
                """);
        UserEntity user = new UserEntity();
        user.setId(31L);
        user.setRoleCode("production-worker");
        user.setCenterId(42L);
        user.setCenterName("B");
        when(userMapper.selectById(31L)).thenReturn(user);
        var order = new OrderMainEntity();
        order.setId(21L);
        order.setCenterId(41L);
        when(orderMainMapper.selectById(21L)).thenReturn(order);
        when(orderMainMapper.selectByIdForUpdate(21L)).thenReturn(order);
        when(userHospitalService.getDataScopeType(31L)).thenReturn(DataScopeTypeEnum.CENTER);
        var dto = new ProductionRecordPageDTO();
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(31L);
            var session = mock(SaSession.class);
            stp.when(StpUtil::getSession).thenReturn(session);
            when(session.get("permissions")).thenReturn(List.of("manufacture:View", "manufacture:Download"));
            assertThrows(BusinessException.class, () -> recordService.getByRecordNo("A"));
            assertEquals(3L, recordService.getRecordDetail(3L).getId());
            assertEquals(1L, recordService.getByRecordNo("free").getId());
            assertEquals(Set.of(1L, 3L), recordService.pageRecords(dto).getRecords().stream()
                    .map(ProductionRecordVO::getId).collect(Collectors.toSet()));
            var statistics = new ProductionRecordStatisticsQueryDTO();
            assertEquals(2L, recordService.getStatistics(statistics).getTotal());
            statistics.setProcessingCenterId(41L);
            assertEquals(0L, recordService.getStatistics(statistics).getTotal());
            dto.setProcessingCenterId(41L);
            assertTrue(recordService.pageRecords(dto).getRecords().isEmpty());
            user.setCenterName(null);
            assertThrows(BusinessException.class, () -> recordService.getRecordDetail(1L));
            user.setCenterName("B");
            when(session.get("permissions")).thenReturn(List.of("manufacture:View"));
            assertThrows(BusinessException.class, () -> recordService.getRecordDetail(1L));
            user.setRoleCode("qc");
            when(session.get("permissions")).thenReturn(List.of("Quality"));
            assertEquals(3L, recordService.getByRecordNo("B").getId());
            assertThrows(BusinessException.class, () -> recordService.getRecordDetail(1L));
            when(session.get("permissions")).thenReturn(List.of("storage:View"));
            assertEquals(3L, recordService.getRecordDetail(3L).getId());
            user.setRoleCode("designer");
            when(session.get("permissions")).thenReturn(List.of("design:View"));
            assertEquals(2L, recordService.getRecordDetail(2L).getId());
            assertThrows(BusinessException.class, () -> recordService.getRecordDetail(1L));
            user.setRoleCode("salesman");
            when(userHospitalService.getDataScopeType(31L)).thenReturn(DataScopeTypeEnum.SELF);
            when(session.get("permissions")).thenReturn(List.of("order:View"));
            when(orderMainMapper.selectList(any())).thenReturn(List.of(order), List.of());
            assertEquals(2L, recordService.getRecordDetail(2L).getId());
            assertThrows(BusinessException.class, () -> recordService.getRecordDetail(2L));
            when(session.get("permissions")).thenReturn(List.of());
            assertThrows(BusinessException.class, () -> recordService.getRecordDetail(3L));
        }
    }

    @Test
    void lastMedicalCardCommitRechecksANonMedicalCardThatFinishedInAnotherTransaction() {
        jdbcTemplate.update("UPDATE production_record SET order_id=91,order_type=1,status=4010 WHERE id=1");
        jdbcTemplate.update("INSERT INTO production_record(id,order_id,order_type,status,is_deleted) VALUES (2,91,2,3020,0)");
        var order = new OrderMainEntity();
        order.setId(91L);
        order.setStatus(4010);
        when(orderMainMapper.selectById(91L)).thenReturn(order);
        when(orderMainMapper.selectByIdForUpdate(91L)).thenReturn(order);

        var medicalWork = new TransactionTemplate(transactionManager);
        medicalWork.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var otherDevice = new TransactionTemplate(transactionManager);
        otherDevice.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        medicalWork.executeWithoutResult(status -> {
            assertEquals(3020, jdbcTemplate.queryForObject("SELECT status FROM production_record WHERE id=2", Integer.class));
            otherDevice.executeWithoutResult(inner ->
                    jdbcTemplate.update("UPDATE production_record SET status=5010,print_finish_time=CURRENT_TIMESTAMP WHERE id=2"));
            jdbcTemplate.update("UPDATE production_record SET status=5010,post_processing_end_time=CURRENT_TIMESTAMP WHERE id=1");
            recordService.triggerFlowIfAllReach(91L, 5010, FlowActionEnum.COMPLETE_POST_PROCESSING);
            recordService.reconcileOrderProductionStatus(91L);
            verifyNoInteractions(flowFacade);
        });
        verify(flowFacade).executeFlow(eq(91L), eq(FlowActionEnum.COMPLETE_POST_PROCESSING), any());
    }

    @Test
    void abandonedAppendPackagesDoNotBlockInitialCards() {
        jdbcTemplate.update("INSERT INTO design_package_batch VALUES(70,21,3020,'CANCELLED',NULL,0),(71,21,3020,'UPLOADING',NULL,1),(72,22,3020,'UPLOADING',NULL,0)");
        jdbcTemplate.update("INSERT INTO design_package VALUES(1,21,70,0),(2,21,71,0),(3,21,72,0),(4,21,73,0)");
        assertEquals(false, recordMapper.hasPendingLaterPackage(21L));
        jdbcTemplate.update("INSERT INTO design_package_batch VALUES(73,21,3020,'UPLOADING',NULL,0)");
        assertEquals(true, recordMapper.hasPendingLaterPackage(21L));
    }

    @Test
    void oldAppendCannotAdvanceOrderAfterTheNextAppendHasDispatched() {
        jdbcTemplate.update("DELETE FROM design_package_batch");
        jdbcTemplate.update("""
                INSERT INTO design_package_batch VALUES
                (70,21,3020,'COMPLETED','2026-11-21 12:00:00',0),
                (80,21,3020,'COMPLETED','2026-11-22 12:00:00',0)
                """);
        jdbcTemplate.update("UPDATE production_record SET order_id=21,batch_id=80 WHERE id=1");
        jdbcTemplate.update("INSERT INTO production_record(id,order_id,batch_id,status,is_deleted) VALUES(2,21,70,5010,0)");
        var order = new OrderMainEntity();
        order.setId(21L);
        order.setStatus(2030);
        when(orderMainMapper.selectById(21L)).thenReturn(order);
        when(orderMainMapper.selectByIdForUpdate(21L)).thenReturn(order);
        recordService.reconcileOrderProductionStatus(21L, 70L);
        verifyNoInteractions(flowFacade);
        jdbcTemplate.update("UPDATE production_record SET status=3020 WHERE batch_id=80");
        recordService.reconcileOrderProductionStatus(21L, 80L);
        verify(flowFacade).executeFlow(eq(21L), eq(com.yigongbao.flow.enums.FlowActionEnum.DOWNLOAD_DATA_PACKAGE), any());
    }

    @Test
    void downloadDataPackage_orderUpdateFails_rollsBackClaimFields() {
        assertTrue(AopUtils.isAopProxy(recordService));

        DesignPackageEntity designPackage = new DesignPackageEntity();
        designPackage.setId(11L);
        designPackage.setOrderId(21L);
        designPackage.setFileUrl("/package.zip");
        when(designPackageMapper.selectById(11L)).thenReturn(designPackage);

        OrderMainEntity order = new OrderMainEntity();
        order.setId(21L);
        order.setStatus(FlowStatusEnum.DESIGN_COMPLETED.getValue());
        when(orderMainMapper.selectById(21L)).thenReturn(order);
        when(orderMainMapper.selectByIdForUpdate(21L)).thenReturn(order);

        UserEntity user = new UserEntity();
        user.setId(31L);
        user.setRealName("生产员A");
        user.setRoleCode("production-worker");
        user.setCenterId(41L);
        user.setCenterName("生产中心A");
        when(userMapper.selectById(31L)).thenReturn(user);
        when(orderMainMapper.update(isNull(), any())).thenThrow(new IllegalStateException("order update failed"));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(31L);
            var session = mock(SaSession.class);
            stp.when(StpUtil::getSession).thenReturn(session);
            when(session.get("permissions")).thenReturn(List.of("manufacture:Download"));
            IllegalStateException exception = assertThrows(IllegalStateException.class,
                    () -> recordService.downloadDataPackage(1L));
            assertEquals("order update failed", exception.getMessage());
        }

        TransactionTemplate verifyTransaction = new TransactionTemplate(transactionManager);
        verifyTransaction.setPropagationBehaviorName("PROPAGATION_REQUIRES_NEW");
        Map<String, Object> row = verifyTransaction.execute(status -> jdbcTemplate.queryForMap("""
                SELECT status, producer_id, producer_name,
                       processing_center_id, processing_center_name
                FROM production_record WHERE id = 1
                """));

        assertNotNull(row);
        assertEquals(FlowStatusEnum.DESIGN_COMPLETED.getValue(), ((Number) row.get("STATUS")).intValue());
        assertNull(row.get("PRODUCER_ID"));
        assertNull(row.get("PRODUCER_NAME"));
        assertNull(row.get("PROCESSING_CENTER_ID"));
        assertNull(row.get("PROCESSING_CENTER_NAME"));
    }

    @Configuration
    @EnableTransactionManagement
    @MapperScan(basePackageClasses = ProductionRecordMapper.class)
    static class TestConfig {
        @Bean ProductionProgressReconciler reconciler(OrderMainMapper orders, IProductionRecordService records) {
            return new ProductionProgressReconciler(orders, records);
        }

        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource("jdbc:h2:mem:claim-center;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource dataSource) throws Exception {
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            return factory.getObject();
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean DesignPackageMapper designPackageMapper() { return mock(DesignPackageMapper.class); }
        @Bean OrderMainMapper orderMainMapper() { return mock(OrderMainMapper.class); }
        @Bean UserHospitalService userHospitalService() { return mock(UserHospitalService.class); }
        @Bean FlowFacade flowFacade() { return mock(FlowFacade.class); }
        @Bean UserMapper userMapper() { return mock(UserMapper.class); }

        @Bean
        ProductionRecordServiceImpl productionRecordService(
                DesignPackageMapper designPackageMapper,
                OrderMainMapper orderMainMapper,
                UserMapper userMapper,
                ApplicationEventPublisher eventPublisher) {
            return new ProductionRecordServiceImpl(
                    mock(CodeGeneratorService.class),
                    designPackageMapper,
                    mock(DesignInstructionMapper.class),
                    mock(DesignDrawingMapper.class),
                    mock(com.yigongbao.module.design.mapper.ProcessingApplicationMapper.class),
                    mock(com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper.class),
                    orderMainMapper,
                    mock(com.yigongbao.module.order.mapper.OrderModificationApplyMapper.class),
                    mock(DeviceMapper.class),
                    userMapper,
                    mock(ProductionProductMapper.class),
                    mock(ProductionProductModelMapper.class),
                    mock(ProductionProcessMapper.class),
                    flowFacade(),
                    mock(FlowCardExcelBuilder.class),
                    mock(ProductLedgerExcelBuilder.class),
                    mock(com.yigongbao.module.basic.file.service.FileService.class),
                    mock(ConfigService.class),
                    mock(UserService.class),
                    userHospitalService(),
                    mock(OrderQueryHelper.class),
                    new ObjectMapper(),
                    eventPublisher,
                    mock(IDeviceUsageCounterService.class),
                    mock(IProductNumberService.class),
                    mock(PrinterRecordUsageChecker.class),
                    mock(PrinterAvailabilityService.class),
                    mock(FlowStatusColorResolver.class));
        }
    }
}
