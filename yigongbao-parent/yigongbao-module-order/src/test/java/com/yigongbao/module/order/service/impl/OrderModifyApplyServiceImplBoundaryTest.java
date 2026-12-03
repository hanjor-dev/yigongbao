package com.yigongbao.module.order.service.impl;

import com.yigongbao.module.order.service.OrderProductionRouteGuard;
import com.yigongbao.module.order.service.OrderPrintCancellationService;
import com.yigongbao.module.order.dto.diff.PrintCancellationSummary;
import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.json.JSONUtil;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.RoleCodeEnum;
import com.yigongbao.common.entity.OrderMainEntity;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import com.yigongbao.module.order.entity.OrderItemEntity;
import com.yigongbao.module.order.entity.OrderFileEntity;
import com.yigongbao.module.order.entity.OrderModificationApplyEntity;
import com.yigongbao.module.order.entity.OrderModificationLogEntity;
import com.yigongbao.module.order.entity.OrderDraftEntity;
import com.yigongbao.module.order.convert.OrderDiffCalculator;
import com.yigongbao.module.order.mapper.OrderFileMapper;
import com.yigongbao.module.order.mapper.OrderItemMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.order.mapper.OrderModificationApplyMapper;
import com.yigongbao.module.order.mapper.OrderModificationLogMapper;
import com.yigongbao.module.order.service.OrderCancelApplyService;
import com.yigongbao.module.order.service.OrderModifyFullService;
import com.yigongbao.module.order.utils.OrderModifyTimeWindowChecker;
import com.yigongbao.module.order.validator.OrderDataValidator;
import com.yigongbao.module.order.validator.OrderDataScopeChecker;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.order.dto.diff.ImageDiff;
import com.yigongbao.module.order.dto.diff.OrderModificationDiff;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.service.UserService;
import com.yigongbao.flow.facade.FlowFacade;
import com.yigongbao.flow.service.FlowOrderService;
import com.yigongbao.module.order.dto.apply.AuditApplyDTO;
import com.yigongbao.module.order.dto.modify.OrderModifyFullDTO;
import com.yigongbao.module.order.dto.modify.ModificationLogPageQueryDTO;
import com.yigongbao.module.order.enums.ApplyStatusEnum;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import java.util.List;
import org.mockito.ArgumentCaptor;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderModifyApplyServiceImplBoundaryTest {

    @BeforeAll
    static void initLambdaCache() {
        Configuration configuration = new Configuration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, OrderMainEntity.class);
        TableInfoHelper.initTableInfo(assistant, OrderItemEntity.class);
        TableInfoHelper.initTableInfo(assistant, OrderFileEntity.class);
        TableInfoHelper.initTableInfo(assistant, OrderModificationApplyEntity.class);
    }

    @Mock private OrderModificationLogMapper logMapper;
    @Mock private OrderProductionRouteGuard productionRouteGuard;
    @Mock private OrderPrintCancellationService printCancellationService;
    @Mock private OrderMainMapper orderMainMapper;
    @Mock private OrderItemMapper itemMapper;
    @Mock private OrderFileMapper fileMapper;
    @Mock private UserService userService;
    @Mock private FlowFacade flowFacade;
    @Mock private FlowOrderService flowOrderService;
    @Mock private OrderModificationApplyMapper applyMapper;
    @Mock private OrderModifyFullService modifyFullService;
    @Mock private OrderDiffCalculator diffCalculator;
    @Mock private OrderModifyTimeWindowChecker timeWindowChecker;
    @Mock private ConfigService configService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private OrderCancelApplyService cancelApplyService;
    @Mock private OrderDataValidator validator;
    @Mock private OrderDataScopeChecker dataScopeChecker;
    @Mock private FileService fileService;

    @InjectMocks
    private OrderModifyApplyServiceImpl service;

    @Test
    void designCancellationStoresServerGeneratedSubmissionSummary() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.DESIGNER.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setDesignerId(1L);
        order.setPhase(20);
        order.setStatus(2030);
        order.setNeedsPhysicalDelivery(1);
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);
        when(diffCalculator.calculateDiff(any(), any(), any(), any())).thenReturn(new OrderModificationDiff());
        when(printCancellationService.inspect(9L)).thenReturn(new PrintCancellationSummary());
        when(applyMapper.insert(any(OrderModificationApplyEntity.class))).thenReturn(1);
        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setNeedsPhysicalDelivery(0);
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            service.submitApply(9L, dto);
        }
        var stored = ArgumentCaptor.forClass(OrderModificationApplyEntity.class);
        verify(applyMapper).insert(stored.capture());
        assertThat(stored.getValue().getModificationDiff()).contains("\"printCancellation\"", "\"submitted\"");
    }

    @Test
    void submittedCancellationCannotBeApprovedWithMissingOrStaleConfirmation() {
        prepareCancellationReview();
        PrintCancellationSummary summary = new PrintCancellationSummary();
        PrintCancellationSummary.Card card = new PrintCancellationSummary.Card();
        card.setId("9007199254740993");
        card.setRecordNo("K-17");
        summary.setCards(List.of(card));
        when(printCancellationService.inspect(9L)).thenReturn(summary);
        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            assertThatThrownBy(() -> service.auditApply(15L, dto)).hasMessageContaining("重新确认");
            dto.setConfirmedRecordIds(List.of());
            assertThatThrownBy(() -> service.auditApply(15L, dto)).hasMessageContaining("重新确认");
            dto.setConfirmedRecordIds(List.of("9007199254740993", "9007199254740993"));
            assertThatThrownBy(() -> service.auditApply(15L, dto)).hasMessageContaining("重新确认");
        }
        verifyNoInteractions(modifyFullService);
        verify(printCancellationService, never()).softDeleteUnclaimed(any(), any());
    }

    @Test
    void approvalOfZeroCardsPersistsBothSnapshotsAndProtectedPackages() {
        var apply = prepareCancellationReview();
        PrintCancellationSummary executed = new PrintCancellationSummary();
        executed.setProtectedPackageIds(List.of("9007199254740993"));
        when(printCancellationService.inspect(9L)).thenReturn(new PrintCancellationSummary());
        when(printCancellationService.softDeleteUnclaimed(9L, 15L)).thenReturn(executed);
        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);
        dto.setConfirmedRecordIds(List.of());
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            service.auditApply(15L, dto);
        }
        var diff = JSONUtil.toBean(apply.getModificationDiff(), OrderModificationDiff.class);
        assertThat(diff.getPrintCancellation().getSubmitted().getCards()).isEmpty();
        assertThat(diff.getPrintCancellation().getExecuted().getProtectedPackageIds()).containsExactly("9007199254740993");
        assertThat(diff.getPrintCancellation().getExecuted().getOriginalOrderType()).isEqualTo(1);
        assertThat(apply.getStatus()).isEqualTo(ApplyStatusEnum.APPROVED.getCode());
    }

    @Test
    void approvedLargeOrderPreservesBothCompleteCardSnapshotsAboveTextCapacity() {
        var apply = prepareCancellationReview();
        var submitted = new PrintCancellationSummary();
        submitted.setCards(java.util.stream.IntStream.range(0, 400).mapToObj(index -> {
            var card = new PrintCancellationSummary.Card();
            card.setId(Long.toString(9_000_000_000_000_000_000L + index));
            card.setRecordNo("FC202612020000" + (1000 + index));
            card.setPackageId("9000000000000000000");
            return card;
        }).toList());
        var diff = new OrderModificationDiff();
        var cancellation = new OrderModificationDiff.PrintCancellation();
        cancellation.setSubmitted(submitted);
        diff.setPrintCancellation(cancellation);
        apply.setModificationDiff(JSONUtil.toJsonStr(diff));
        assertThat(apply.getModificationDiff().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThan(65536);
        var executed = new PrintCancellationSummary();
        executed.setCards(submitted.getCards());
        executed.setProtectedPackageIds(List.of("9000000000000000000"));
        when(printCancellationService.inspect(9L)).thenReturn(submitted);
        when(printCancellationService.softDeleteUnclaimed(9L, 15L)).thenReturn(executed);
        var dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);
        dto.setConfirmedRecordIds(submitted.getCards().stream().map(PrintCancellationSummary.Card::getId).toList());
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            service.auditApply(15L, dto);
        }
        assertThat(apply.getModificationDiff().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isGreaterThan(65535);
        var saved = JSONUtil.toBean(apply.getModificationDiff(), OrderModificationDiff.class).getPrintCancellation();
        assertThat(saved.getSubmitted().getCards()).isEqualTo(submitted.getCards());
        assertThat(saved.getExecuted().getCards()).isEqualTo(executed.getCards());
    }

    @Test
    void unmarkedHistoricalCancellationCanOnlyBeRejected() {
        var apply = prepareCancellationReview();
        apply.setModificationDiff("{}");
        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            assertThatThrownBy(() -> service.auditApply(15L, dto)).hasMessageContaining("重新提交");
            dto.setResult(AuditApplyDTO.RESULT_REJECTED);
            service.auditApply(15L, dto);
        }
        assertThat(apply.getStatus()).isEqualTo(ApplyStatusEnum.REJECTED.getCode());
        verifyNoInteractions(printCancellationService);
    }

    @Test
    void approvalAndDetailRecheckTimeAfterTakingTheLocks() {
        var apply = prepareCancellationReview();
        var expired = new OrderModificationApplyEntity();
        org.springframework.beans.BeanUtils.copyProperties(apply, expired);
        expired.setExpireTime(java.time.LocalDateTime.now());
        when(applyMapper.selectByIdForUpdate(15L)).thenReturn(expired);
        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            assertThatThrownBy(() -> service.auditApply(15L, dto)).hasMessageContaining("过期");
            var detail = service.getApplyDetail(15L);
            assertThat(detail.getStatus()).isEqualTo(ApplyStatusEnum.EXPIRED.getCode());
            assertThat(detail.getCurrentPrintCancellation()).isNull();
        }
        verifyNoInteractions(printCancellationService);
    }

    @Test
    void approvalRefusesAlreadyWorkedCardAndCombinedOrderTypeChange() {
        OrderModificationApplyEntity apply = prepareCancellationReview();
        PrintCancellationSummary blocked = new PrintCancellationSummary();
        blocked.setBlockingReason("流转卡 K-17 已被认领");
        when(printCancellationService.inspect(9L)).thenReturn(blocked);
        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            assertThat(service.getApplyDetail(15L).getCurrentPrintCancellation().getBlockingReason()).contains("K-17");
            assertThatThrownBy(() -> service.auditApply(15L, dto)).hasMessageContaining("K-17");
            apply.setModificationContent("{\"needsPhysicalDelivery\":0,\"orderType\":2}");
            org.mockito.Mockito.doThrow(new com.yigongbao.common.exception.BusinessException("已有生产资料"))
                    .when(productionRouteGuard).check(any(), eq(2), org.mockito.ArgumentMatchers.isNull());
            assertThatThrownBy(() -> service.auditApply(15L, dto)).hasMessageContaining("已有生产资料");
        }
        verifyNoInteractions(modifyFullService);
    }

    private OrderModificationApplyEntity prepareCancellationReview() {
        UserEntity manager = new UserEntity();
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());
        UserEntity applicant = new UserEntity();
        applicant.setRoleCode(RoleCodeEnum.DESIGNER.getCode());
        when(userService.getById(1L)).thenReturn(applicant);
        when(userService.getById(2L)).thenReturn(manager);
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setDesignerId(1L);
        order.setNeedsPhysicalDelivery(1);
        order.setPhase(20);
        order.setStatus(2030);
        order.setOrderType(1);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);
        var apply = new OrderModificationApplyEntity();
        apply.setId(15L);
        apply.setOrderId(9L);
        apply.setApplyUserId(1L);
        apply.setApplyUserName("申请人");
        apply.setApplyPhase(20);
        apply.setStatus(ApplyStatusEnum.PENDING.getCode());
        apply.setExpireTime(java.time.LocalDateTime.now().plusHours(1));
        apply.setModificationContent("{\"needsPhysicalDelivery\":0}");
        apply.setModificationDiff("{\"printCancellation\":{\"submitted\":{\"cards\":[]}}}");
        when(applyMapper.selectById(15L)).thenReturn(apply);
        when(applyMapper.selectByIdForUpdate(15L)).thenReturn(apply);
        when(applyMapper.update(any(), any())).thenReturn(1);
        when(applyMapper.updateById(apply)).thenReturn(1);
        return apply;
    }

    @Test
    void canApply_readsPendingCancelApplicationFromLiveApplicationState() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setIsDeleted(0);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());

        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);
        when(userService.getById(1L)).thenReturn(user);
        when(applyMapper.selectList(any())).thenReturn(List.of());
        when(cancelApplyService.hasPendingCancelApply(9L)).thenReturn(true);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThat(service.canApply(9L)).isFalse();
        }
    }

    @Test
    void modifyOrderFullV2_rejectsAdministratorWhenPendingModificationApplyExists() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.ADMIN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setIsDeleted(0);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());

        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);
        when(userService.getById(1L)).thenReturn(user);
        when(applyMapper.hasPendingForUpdate(9L, order.getPhase())).thenReturn(true);
        when(cancelApplyService.hasPendingCancelApply(9L)).thenReturn(false);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThatThrownBy(() -> service.modifyOrderFullV2(9L, new OrderModifyFullDTO()))
                    .isInstanceOf(com.yigongbao.common.exception.BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCodeEnum.ORDER_MODIFY_APPLY_PENDING.getCode());
        }
        verify(modifyFullService, never()).modifyOrderFull(anyLong(), any(OrderModifyFullDTO.class));
    }

    @Test
    void getApplyDetail_replacesFileIdsWithOriginalNames() {
        UserEntity manager = new UserEntity();
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());
        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setId(3L);
        apply.setOrderId(9L);
        OrderMainEntity owner = new OrderMainEntity();
        owner.setId(9L);
        owner.setOrderCode("20261202000001");
        owner.setPublicOrderCode("PUBLIC");
        when(orderMainMapper.selectById(9L)).thenReturn(owner);
        apply.setModificationDiff(JSONUtil.toJsonStr(diffWithFileId("file-1")));
        FileVO file = new FileVO();
        file.setId("file-1");
        file.setFileName("影像报告.zip");

        when(userService.getById(1L)).thenReturn(manager);
        when(applyMapper.selectById(3L)).thenReturn(apply);
        when(fileService.listByIds(List.of("file-1"))).thenReturn(List.of(file));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);

            assertThat(service.getApplyDetail(3L).getDiff().getImageReport().getAdded())
                    .containsExactly("影像报告.zip");
        }
    }

    @Test
    void getApplyDetail_usesPublicOrderCodeForTheExistingOrderField() {
        UserEntity manager = new UserEntity();
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());
        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setId(4L);
        apply.setOrderId(9L);
        apply.setOrderCode("ORD-9");
        apply.setModificationDiff("{}");
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPublicOrderCode("YGABC123456");

        when(userService.getById(1L)).thenReturn(manager);
        when(applyMapper.selectById(4L)).thenReturn(apply);
        when(orderMainMapper.selectById(9L)).thenReturn(order);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);

            var result = service.getApplyDetail(4L);

            assertThat(result.getOrderCode()).isEqualTo("YGABC123456");
            assertThat(apply.getOrderCode()).isEqualTo("ORD-9");
            assertThat(result.getPublicOrderCode()).isEqualTo("YGABC123456");
        }
    }

    @Test
    void getApplyDetail_resolvesHistoricalOrderTypesFromRawValuesOnly() {
        UserEntity manager = new UserEntity();
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());
        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setOrderId(9L);
        String snapshot = """
                {"infoFields":[
                  {"fieldName":"orderType","oldValue":"1","newValue":"2","oldDisplay":"机构类型","newDisplay":"机构编码前缀"},
                  {"fieldName":"businessType","oldValue":"11.1","oldDisplay":"历史业务名"},
                  {"fieldName":"orderType","oldValue":"legacy","oldDisplay":"旧名称","newValue":"1"}]}
                """;
        apply.setModificationDiff(snapshot);
        when(applyMapper.selectById(4L)).thenReturn(apply);
        when(userService.getById(1L)).thenReturn(manager);
        when(orderMainMapper.selectById(9L)).thenReturn(new OrderMainEntity());
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            var fields = service.getApplyDetail(4L).getDiff().getInfoFields();
            assertThat(fields.get(0).getOldDisplay()).isEqualTo("医疗器械");
            assertThat(fields.get(0).getNewDisplay()).isEqualTo("非医疗器械");
            assertThat(fields.get(0).getNewValue()).isEqualTo("2");
            assertThat(fields.get(1).getOldDisplay()).isEqualTo("历史业务名");
            assertThat(fields.get(2).getOldDisplay()).isEqualTo("旧名称");
            assertThat(fields.get(2).getNewDisplay()).isEqualTo("医疗器械");
            assertThat(apply.getModificationDiff()).isEqualTo(snapshot);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "orderInfo, 订单类型=机构类型，业务类型=A, 订单类型=医疗器械，业务类型=A, 订单类型=机构编码前缀，数据评估意见=订单类型=机构类型, 订单类型=非医疗器械，数据评估意见=订单类型=机构类型",
            "orderInfo, 订单类型=2, 订单类型=非医疗器械, 订单类型=1, 订单类型=医疗器械",
            "orderInfo, 订单类型=机构类型备注, 订单类型=机构类型备注, 订单类型=非医疗器械, 订单类型=非医疗器械",
            "orderInfo, 数据评估意见=订单类型=机构类型, 数据评估意见=订单类型=机构类型, , ",
            "items, 订单类型=机构类型, 订单类型=机构类型, 订单类型=机构编码前缀, 订单类型=机构编码前缀"
    })
    void listModificationLogs_displaysHistoricalOrderTypes(String field, String oldValue, String expectedOld,
                                                           String newValue, String expectedNew) {
        OrderModificationLogEntity log = new OrderModificationLogEntity();
        log.setFieldName(field);
        log.setOldValue(oldValue);
        log.setNewValue(newValue);
        Page<OrderModificationLogEntity> page = new Page<>();
        page.setRecords(List.of(log));
        when(logMapper.selectPage(any(), any())).thenReturn(page);

        var result = service.listModificationLogs(9L, new ModificationLogPageQueryDTO()).getRecords().get(0);

        assertThat(result.getOldValue()).isEqualTo(expectedOld);
        assertThat(result.getNewValue()).isEqualTo(expectedNew);
        assertThat(log.getOldValue()).isEqualTo(oldValue);
        assertThat(log.getNewValue()).isEqualTo(newValue);
    }

    private OrderModificationDiff diffWithFileId(String fileId) {
        ImageDiff imageDiff = new ImageDiff();
        imageDiff.setAdded(List.of(fileId));
        OrderModificationDiff diff = new OrderModificationDiff();
        diff.setImageReport(imageDiff);
        return diff;
    }

    @Test
    void submitApply_rejectsNullPayload() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        when(userService.getById(1L)).thenReturn(user);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            var exception = assertThrows(com.yigongbao.common.exception.BusinessException.class,
                    () -> service.submitApply(9L, null));
            assertThat(exception.getCode()).isEqualTo(ErrorCodeEnum.INVALID_PARAMETER.getCode());
        }
    }

    @Test
    void submitApply_rejectsMissingOrder() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(null);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            var exception = assertThrows(com.yigongbao.common.exception.BusinessException.class,
                    () -> service.submitApply(9L, new OrderModifyFullDTO()));
            assertThat(exception.getCode()).isEqualTo(ErrorCodeEnum.ORDER_NOT_FOUND.getCode());
        }
    }

    @Test
    void auditApply_rejectsNonManager() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.DESIGNER.getCode());
        when(userService.getById(1L)).thenReturn(user);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            var exception = assertThrows(com.yigongbao.common.exception.BusinessException.class,
                    () -> service.auditApply(9L, new AuditApplyDTO()));
            assertThat(exception.getCode()).isEqualTo(ErrorCodeEnum.ORDER_MODIFY_AUDIT_NO_PERMISSION.getCode());
        }
    }

    @Test
    void submitApply_success_persistsDiffAndPublishesEvent() {
        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setRealName("业务员");
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setOrderCode("ORD-9");
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());
        order.setOperatorId(1L);
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);
        when(cancelApplyService.hasPendingCancelApply(9L)).thenReturn(false);
        when(applyMapper.selectList(any())).thenReturn(java.util.List.of());
        when(itemMapper.selectList(any())).thenReturn(java.util.List.of());
        when(fileMapper.selectList(any())).thenReturn(java.util.List.of());
        when(diffCalculator.calculateDiff(any(OrderDraftEntity.class), any(), any(), any()))
                .thenReturn(new com.yigongbao.module.order.dto.diff.OrderModificationDiff());
        when(configService.getConfigValue(any())).thenReturn("20");
        doAnswer(invocation -> {
            OrderModificationApplyEntity apply = invocation.getArgument(0);
            apply.setId(88L);
            return 1;
        }).when(applyMapper).insert(any(OrderModificationApplyEntity.class));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            OrderModifyFullDTO request = new OrderModifyFullDTO();
            request.setProvideUdi(0);
            Long applyId = service.submitApply(9L, request);
            assertThat(applyId).isEqualTo(88L);
        }

        verify(applyMapper).insert(any(OrderModificationApplyEntity.class));
        ArgumentCaptor<OrderModificationApplyEntity> applyCaptor =
                ArgumentCaptor.forClass(OrderModificationApplyEntity.class);
        verify(applyMapper).insert(applyCaptor.capture());
        assertThat(applyCaptor.getValue().getApplyPhase())
                .isEqualTo(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());
        assertThat(JSONUtil.parseObj(applyCaptor.getValue().getModificationContent())
                .getInt("provideUdi")).isZero();
        verify(orderMainMapper, never()).updateById(order);
        verify(diffCalculator).calculateDiff(any(OrderDraftEntity.class), any(), any(), any());
        verify(eventPublisher).publishEvent(any());
    }

    @Test
    void submitApply_allowsAssignedDesignerInDesignPhase() {
        UserEntity designer = new UserEntity();
        designer.setId(2L);
        designer.setRealName("设计师");
        designer.setRoleCode(RoleCodeEnum.DESIGNER.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setOrderCode("ORD-9");
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.DESIGN.getValue());
        order.setOperatorId(99L);
        order.setDesignerId(1L);
        when(userService.getById(1L)).thenReturn(designer);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);
        when(cancelApplyService.hasPendingCancelApply(9L)).thenReturn(false);
        when(applyMapper.selectList(any())).thenReturn(java.util.List.of());
        when(itemMapper.selectList(any())).thenReturn(java.util.List.of());
        when(fileMapper.selectList(any())).thenReturn(java.util.List.of());
        when(diffCalculator.calculateDiff(any(OrderDraftEntity.class), any(), any(), any()))
                .thenReturn(new com.yigongbao.module.order.dto.diff.OrderModificationDiff());
        when(configService.getConfigValue(any())).thenReturn("20");
        doAnswer(invocation -> {
            OrderModificationApplyEntity apply = invocation.getArgument(0);
            apply.setId(89L);
            return 1;
        }).when(applyMapper).insert(any(OrderModificationApplyEntity.class));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThat(service.submitApply(9L, new OrderModifyFullDTO())).isEqualTo(89L);
        }
    }

    @Test
    void submitApply_rejectsBusinessRoleInProductionPhase() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.PRINT.getValue());
        order.setOperatorId(1L);
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThatThrownBy(() -> service.submitApply(9L, new OrderModifyFullDTO()))
                    .isInstanceOf(com.yigongbao.common.exception.BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCodeEnum.ORDER_MODIFY_FIELD_NOT_ALLOWED.getCode());
        }
    }

    @Test
    void submitApply_rejectsBusinessRoleWithinDirectModificationWindow() {
        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());
        order.setOperatorId(1L);
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);
        when(cancelApplyService.hasPendingCancelApply(9L)).thenReturn(false);
        when(timeWindowChecker.isWithinTimeWindow(any())).thenReturn(true);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThatThrownBy(() -> service.submitApply(9L, new OrderModifyFullDTO()))
                    .isInstanceOf(com.yigongbao.common.exception.BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCodeEnum.ORDER_MODIFY_TIME_WINDOW_EXCEEDED.getCode());
        }
    }

    @Test
    void auditApply_rejectsApplicantApprovingOwnApplication() {
        UserEntity manager = new UserEntity();
        manager.setId(1L);
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());
        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setId(9L);
        apply.setOrderId(19L);
        apply.setApplyUserId(1L);
        apply.setStatus(ApplyStatusEnum.PENDING.getCode());
        apply.setExpireTime(java.time.LocalDateTime.now().plusHours(1));
        when(userService.getById(1L)).thenReturn(manager);
        when(applyMapper.selectById(9L)).thenReturn(apply);
        when(applyMapper.selectByIdForUpdate(9L)).thenReturn(apply);

        OrderMainEntity order = new OrderMainEntity();
        order.setId(19L);
        when(orderMainMapper.selectByIdForUpdate(19L)).thenReturn(order);
        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThatThrownBy(() -> service.auditApply(9L, dto))
                    .isInstanceOf(com.yigongbao.common.exception.BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCodeEnum.ORDER_MODIFY_AUDIT_NO_PERMISSION.getCode());
        }
    }

    @Test
    void modifyOrderFullV2_returnsApprovalRequiredForBusinessRoleInDesignPhase() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.DESIGN.getValue());
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThat(service.modifyOrderFullV2(9L, new OrderModifyFullDTO())).isEqualTo(-1);
        }
        verify(modifyFullService, org.mockito.Mockito.never())
                .modifyOrderFull(any(), any());
    }

    @Test
    void modifyOrderFullV2_returnsApprovalRequiredForAssignedDesignerInDesignPhase() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.DESIGNER.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.DESIGN.getValue());
        order.setDesignerId(1L);
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThat(service.modifyOrderFullV2(9L, new OrderModifyFullDTO())).isEqualTo(-1);
        }
        verify(modifyFullService, org.mockito.Mockito.never())
                .modifyOrderFull(any(), any());
    }

    @Test
    void modifyOrderFullV2_rechecksWindowBeforeDirectModification() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());
        order.setCreateTime(java.time.LocalDateTime.now());
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);
        when(timeWindowChecker.isWithinTimeWindow(any())).thenReturn(true, false);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThat(service.modifyOrderFullV2(9L, new OrderModifyFullDTO())).isEqualTo(-1);
        }
        verify(modifyFullService, org.mockito.Mockito.never())
                .modifyOrderFull(any(), any());
    }

    @Test
    void modifyOrderFullV2_allowsOwnerToModifyDataAuditRejectedOrderOutsideWindow() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());
        order.setStatus(com.yigongbao.flow.enums.FlowStatusEnum.DATA_AUDIT_REJECTED.getValue());
        order.setOperatorId(1L);
        order.setCreateTime(java.time.LocalDateTime.now().minusDays(1));
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);
        when(applyMapper.selectCount(any())).thenReturn(0L);
        when(cancelApplyService.hasPendingCancelApply(9L)).thenReturn(false);
        when(timeWindowChecker.isWithinTimeWindow(any())).thenReturn(false);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThat(service.modifyOrderFullV2(9L, new OrderModifyFullDTO())).isEqualTo(1);
        }
        verify(modifyFullService).modifyOrderFull(eq(9L), any(OrderModifyFullDTO.class));
    }

    @Test
    void modifyOrderFullV2_rejectsNonOwnerFromDirectlyModifyingDataAuditRejectedOrder() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());
        order.setStatus(com.yigongbao.flow.enums.FlowStatusEnum.DATA_AUDIT_REJECTED.getValue());
        order.setOperatorId(2L);
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThatThrownBy(() -> service.modifyOrderFullV2(9L, new OrderModifyFullDTO()))
                    .isInstanceOf(com.yigongbao.common.exception.BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCodeEnum.ORDER_NOT_BELONG_TO_USER.getCode());
        }
        verify(modifyFullService, org.mockito.Mockito.never())
                .modifyOrderFull(any(), any());
    }

    @Test
    void modifyOrderFullV2_allowsAdminDirectlyOutsideTimeWindow() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.ADMIN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.PRINT.getValue());
        order.setCreateTime(java.time.LocalDateTime.now().minusDays(1));
        when(userService.getById(1L)).thenReturn(user);

        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThat(service.modifyOrderFullV2(9L, new OrderModifyFullDTO())).isEqualTo(1);
        }
        verify(modifyFullService).modifyOrderFull(eq(9L), any(OrderModifyFullDTO.class));
    }

    @Test
    void auditApply_rejection_updatesApplicationAndPublishesNotifications() {
        UserEntity manager = new UserEntity();
        manager.setId(2L);
        manager.setRealName("设计管理员");
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());
        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setId(9L);
        apply.setOrderId(19L);
        apply.setApplyUserId(1L);
        apply.setApplyUserName("业务员");
        apply.setStatus(ApplyStatusEnum.PENDING.getCode());
        apply.setExpireTime(java.time.LocalDateTime.now().plusHours(1));
        OrderMainEntity order = new OrderMainEntity();
        order.setId(19L);
        order.setOrderCode("ORD-19");
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());
        order.setOperatorId(1L);

        when(userService.getById(2L)).thenReturn(manager);
        when(applyMapper.selectById(9L)).thenReturn(apply);
        when(applyMapper.selectByIdForUpdate(9L)).thenReturn(apply);
        when(orderMainMapper.selectByIdForUpdate(19L)).thenReturn(order);
        when(applyMapper.update(any(), any())).thenReturn(1);
        when(applyMapper.updateById(apply)).thenReturn(1);
        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_REJECTED);
        dto.setRemark("资料不完整");

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            service.auditApply(9L, dto);
        }

        assertThat(apply.getStatus()).isEqualTo(ApplyStatusEnum.REJECTED.getCode());
        verifyNoInteractions(modifyFullService);
        assertThat(apply.getAuditRemark()).isEqualTo("资料不完整");
        assertThat(apply.getAuditUserId()).isEqualTo(2L);
        verify(applyMapper).updateById(apply);
        verify(eventPublisher, times(2)).publishEvent(any());
    }

    @Test
    void auditApply_approvalResetsOnlyDesignAuditStatus() {
        UserEntity manager = new UserEntity();
        manager.setId(2L);
        manager.setRealName("设计管理员");
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());
        UserEntity applicant = new UserEntity();
        applicant.setRoleCode(RoleCodeEnum.SALESMAN.getCode());

        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setId(10L);
        apply.setOrderId(20L);
        apply.setApplyUserId(1L);
        apply.setApplyUserName("业务员");
        apply.setStatus(ApplyStatusEnum.PENDING.getCode());
        apply.setExpireTime(java.time.LocalDateTime.now().plusHours(1));
        apply.setModificationContent("{}");

        OrderMainEntity order = new OrderMainEntity();
        order.setId(20L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());

        when(userService.getById(2L)).thenReturn(manager);
        when(userService.getById(1L)).thenReturn(applicant);
        when(applyMapper.selectById(10L)).thenReturn(apply);
        when(applyMapper.selectByIdForUpdate(10L)).thenReturn(apply);
        when(orderMainMapper.selectByIdForUpdate(20L)).thenReturn(order);
        when(applyMapper.update(any(), any())).thenReturn(1);
        when(applyMapper.updateById(apply)).thenReturn(1);
        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            service.auditApply(10L, dto);
        }

        var approved = ArgumentCaptor.forClass(OrderModifyFullDTO.class);
        verify(modifyFullService).modifyOrderFull(eq(20L), approved.capture(), eq(true),
                eq(1L), eq("业务员"), eq(RoleCodeEnum.SALESMAN.getCode()), eq(10L));
        assertThat(approved.getValue().getProvideUdi()).isNull();
        ArgumentCaptor<LambdaUpdateWrapper<OrderMainEntity>> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(orderMainMapper).update(any(), captor.capture());
        assertThat(captor.getValue().getSqlSet()).doesNotContain("regionalAuditStatus");
        assertThat(captor.getValue().getSqlSet()).contains("designAuditStatus");
    }

    @Test
    void auditApply_rejectsWhenPendingApplicationWasAlreadyClaimed() {
        UserEntity manager = new UserEntity();
        manager.setId(2L);
        manager.setRealName("设计管理员");
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());
        UserEntity applicant = new UserEntity();
        applicant.setRoleCode(RoleCodeEnum.SALESMAN.getCode());

        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setId(11L);
        apply.setOrderId(21L);
        apply.setApplyUserId(1L);
        apply.setApplyUserName("业务员");
        apply.setStatus(ApplyStatusEnum.PENDING.getCode());
        apply.setExpireTime(java.time.LocalDateTime.now().plusHours(1));
        apply.setModificationContent("{}");

        OrderMainEntity order = new OrderMainEntity();
        order.setId(21L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());

        when(userService.getById(2L)).thenReturn(manager);
        when(userService.getById(1L)).thenReturn(applicant);
        when(applyMapper.selectById(11L)).thenReturn(apply);
        when(applyMapper.selectByIdForUpdate(11L)).thenReturn(apply);
        when(orderMainMapper.selectByIdForUpdate(21L)).thenReturn(order);
        when(applyMapper.update(any(), any())).thenReturn(0);

        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            assertThatThrownBy(() -> service.auditApply(11L, dto))
                    .isInstanceOf(com.yigongbao.common.exception.BusinessException.class)
                    .hasMessageContaining("申请不是待审核状态");
        }

        verify(modifyFullService, never()).modifyOrderFull(anyLong(), any(), eq(true), anyLong(), anyString(), anyString());
    }

    @Test
    void auditApply_expiresApplicationWhenOrderPhaseChanged() {
        UserEntity manager = new UserEntity();
        manager.setId(2L);
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());
        UserEntity applicant = new UserEntity();
        applicant.setId(1L);
        applicant.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setId(12L);
        apply.setOrderId(19L);
        apply.setApplyUserId(1L);
        apply.setApplyPhase(com.yigongbao.flow.enums.FlowPhaseEnum.ORDER.getValue());
        apply.setStatus(ApplyStatusEnum.PENDING.getCode());
        apply.setExpireTime(java.time.LocalDateTime.now().plusHours(1));
        OrderMainEntity order = new OrderMainEntity();
        order.setId(19L);
        order.setPhase(com.yigongbao.flow.enums.FlowPhaseEnum.DESIGN.getValue());
        when(userService.getById(2L)).thenReturn(manager);
        when(userService.getById(1L)).thenReturn(applicant);
        when(applyMapper.selectById(12L)).thenReturn(apply);
        when(applyMapper.selectByIdForUpdate(12L)).thenReturn(apply);
        when(orderMainMapper.selectByIdForUpdate(19L)).thenReturn(order);
        when(applyMapper.update(any(), any(LambdaUpdateWrapper.class))).thenReturn(1);

        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            assertThatThrownBy(() -> service.auditApply(12L, dto))
                    .isInstanceOf(com.yigongbao.common.exception.BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCodeEnum.ORDER_MODIFY_APPLY_EXPIRED.getCode());
        }
    }

    @Test
    void modifyOrderFullV2_checksOrderDataScopeBeforeDecision() {
        UserEntity user = new UserEntity();
        user.setRoleCode(RoleCodeEnum.SALESMAN.getCode());
        OrderMainEntity order = new OrderMainEntity();
        order.setId(9L);
        order.setPhase(10);
        order.setCreateTime(java.time.LocalDateTime.now());
        when(userService.getById(1L)).thenReturn(user);
        when(orderMainMapper.selectByIdForUpdate(9L)).thenReturn(order);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            service.modifyOrderFullV2(9L, new OrderModifyFullDTO());
        }

        verify(dataScopeChecker).checkOrderAccess(9L, RoleCodeEnum.SALESMAN.getCode());
    }

    @Test
    void auditApply_returnsExpiredErrorWhenCleanupAlreadyMarkedApplicationExpired() {
        UserEntity manager = new UserEntity();
        manager.setId(2L);
        manager.setRoleCode(RoleCodeEnum.DESIGNER_MANAGER.getCode());

        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setId(12L);
        apply.setOrderId(22L);
        apply.setApplyUserId(1L);
        apply.setStatus(ApplyStatusEnum.EXPIRED.getCode());
        apply.setExpireTime(java.time.LocalDateTime.now().minusMinutes(1));

        when(userService.getById(2L)).thenReturn(manager);
        when(applyMapper.selectById(12L)).thenReturn(apply);
        when(applyMapper.selectByIdForUpdate(12L)).thenReturn(apply);

        OrderMainEntity order = new OrderMainEntity();
        order.setId(22L);
        when(orderMainMapper.selectByIdForUpdate(22L)).thenReturn(order);
        AuditApplyDTO dto = new AuditApplyDTO();
        dto.setResult(AuditApplyDTO.RESULT_APPROVED);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            assertThatThrownBy(() -> service.auditApply(12L, dto))
                    .isInstanceOf(com.yigongbao.common.exception.BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCodeEnum.ORDER_MODIFY_APPLY_EXPIRED.getCode());
        }

        verify(modifyFullService, never()).modifyOrderFull(anyLong(), any(), eq(true), anyLong(), anyString(), anyString());
    }

    @Test
    void statusDescriptionUsesApplyStatusCodes() throws Exception {
        java.lang.reflect.Method method = OrderModifyApplyServiceImpl.class
                .getDeclaredMethod("getStatusDesc", Integer.class);
        method.setAccessible(true);

        assertThat(method.invoke(service, 1)).isEqualTo("待审核");
        assertThat(method.invoke(service, 2)).isEqualTo("已通过");
        assertThat(method.invoke(service, 3)).isEqualTo("已驳回");
        assertThat(method.invoke(service, 4)).isEqualTo("已过期");
    }
}
