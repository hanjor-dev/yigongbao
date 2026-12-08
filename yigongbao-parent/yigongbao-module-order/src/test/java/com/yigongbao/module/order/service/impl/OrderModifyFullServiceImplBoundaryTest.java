package com.yigongbao.module.order.service.impl;

import com.yigongbao.module.order.service.OrderProductionRouteGuard;
import cn.dev33.satoken.stp.StpUtil;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.flow.facade.FlowFacade;
import com.yigongbao.module.basic.hospitalDept.service.HospitalDeptService;
import com.yigongbao.module.order.mapper.OrderFileMapper;
import com.yigongbao.module.order.mapper.OrderItemMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.order.mapper.OrderModificationLogMapper;
import com.yigongbao.module.order.mapper.OrderModificationApplyMapper;
import com.yigongbao.module.order.entity.OrderItemEntity;
import com.yigongbao.module.order.entity.OrderModificationLogEntity;
import com.yigongbao.module.order.entity.OrderFileEntity;
import com.yigongbao.module.order.dto.modify.OrderModifyFullDTO;
import com.yigongbao.module.system.dict.vo.DictVO;
import com.yigongbao.module.order.validator.OrderDataValidator;
import com.yigongbao.module.order.validator.OrderDataScopeChecker;
import com.yigongbao.module.system.dict.service.DictService;
import com.yigongbao.module.system.org.service.OrgService;
import com.yigongbao.module.system.org.entity.OrgEntity;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;
import org.mockito.ArgumentCaptor;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderModifyFullServiceImplBoundaryTest {

    @Mock private OrderProductionRouteGuard productionRouteGuard;
    @Mock private OrderMainMapper orderMainMapper;
    @Mock private OrderItemMapper orderItemMapper;
    @Mock private OrderFileMapper orderFileMapper;
    @Mock private OrderModificationLogMapper logMapper;
    @Mock private OrderModificationApplyMapper applyMapper;
    @Mock private OrderDataValidator validator;
    @Mock private OrderDataScopeChecker dataScopeChecker;
    @Mock private FlowFacade flowFacade;
    @Mock private OrgService orgService;
    @Mock private HospitalDeptService hospitalDeptService;
    @Mock private UserService userService;
    @Mock private DictService dictService;

    @InjectMocks
    private OrderModifyFullServiceImpl service;

    @org.junit.jupiter.api.BeforeEach
    void allowLogInsert() {
        when(logMapper.insert(any(OrderModificationLogEntity.class))).thenReturn(1);
    }

    @Test
    void onlyClaimedServerMarkedApplicationCanChangeDeliveryAndKeepsDesignState() {
        var order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderType(1);
        order.setProvideUdi(1);
        order.setNeedsPhysicalDelivery(1);
        order.setPhase(20);
        order.setStatus(2030);
        var dto = new OrderModifyFullDTO();
        dto.setNeedsPhysicalDelivery(0);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        assertThatThrownBy(() -> service.modifyOrderFull(7L, dto, true, 1L, "审核人", "ADMIN", 15L))
                .isInstanceOf(BusinessException.class);
        when(applyMapper.hasClaimedPrintCancellation(7L, 15L)).thenReturn(true);
        when(orderMainMapper.updateById(order)).thenReturn(1);
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(2L);
            service.modifyOrderFull(7L, dto, true, 1L, "申请人", "DESIGNER", 15L);
        }
        assertThat(order.getNeedsPhysicalDelivery()).isZero();
        assertThat(order.getVersion()).isOne();
        assertThat(order.getPhase()).isEqualTo(20);
        assertThat(order.getStatus()).isEqualTo(2030);
        assertThat(order.getProvideUdi()).isOne();
        var entry = ArgumentCaptor.forClass(OrderModificationLogEntity.class);
        verify(logMapper).insert(entry.capture());
        assertThat(entry.getValue().getApplyId()).isEqualTo(15L);
        verify(productionRouteGuard).check(order, 1, null);
    }

    @Test
    void changingOnlyProvideUdiPersistsAndLogsTheChange() {
        var order = new OrderMainEntity();
        order.setId(7L);
        order.setPhase(20);
        order.setVersion(0);
        order.setOrderType(1);
        order.setProvideUdi(0);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderMainMapper.updateById(order)).thenReturn(1);

        var request = new OrderModifyFullDTO();
        request.setProvideUdi(1);
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            service.modifyOrderFull(7L, request, true, 1L, "审核人", "ADMIN");
            assertThat(order.getProvideUdi()).isEqualTo(1);
            var log = ArgumentCaptor.forClass(OrderModificationLogEntity.class);
            verify(logMapper).insert(log.capture());
            assertThat(log.getValue().getNewValue()).contains("提供UDI码=是");

            // 旧申请没有此字段，审批修改其他信息后仍应保留勾选。
            var oldRequest = new OrderModifyFullDTO();
            oldRequest.setPatientName("张三");
            service.modifyOrderFull(7L, oldRequest, true, 1L, "审核人", "ADMIN");
            assertThat(order.getProvideUdi()).isEqualTo(1);

            var changeType = new OrderModifyFullDTO();
            changeType.setOrderType(2);
            service.modifyOrderFull(7L, changeType, true, 1L, "审核人", "ADMIN");
            assertThat(order.getProvideUdi()).isZero();
        }
    }

    @Test
    void routeChangesAreRecheckedAgainstProductionEvidenceWhileOrderIsLocked() {
        var order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderType(1);
        order.setNeedsPhysicalDelivery(1);
        var dto = new OrderModifyFullDTO();
        dto.setOrderType(2);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        org.mockito.Mockito.doCallRealMethod().when(productionRouteGuard).check(order, 2, 1);
        when(productionRouteGuard.hasProductionData(7L)).thenReturn(true);
        assertThat(assertThrows(BusinessException.class, () -> service.modifyOrderFull(
                7L, dto, true, 1L, "审核人", "ADMIN")).getMessage()).contains("生产资料");
        verify(orderMainMapper, never()).updateById(order);
    }

    @Test
    void modifyOrderFull_rejectsMissingOrder() {
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.modifyOrderFull(7L, new OrderModifyFullDTO(), true, 1L, "管理员", "ADMIN"));

        assertThat(exception.getCode()).isEqualTo(ErrorCodeEnum.DATA_NOT_FOUND.getCode());
    }

    @Test
    void modifyOrderFull_rejectsDesignerOutsideDesignPhase() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setPhase(10);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        UserEntity designer = new UserEntity();
        designer.setRoleCode(com.yigongbao.common.enums.RoleCodeEnum.DESIGNER.getCode());
        when(userService.getById(1L)).thenReturn(designer);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> service.modifyOrderFull(7L, new OrderModifyFullDTO(), false, 1L, "设计师",
                            com.yigongbao.common.enums.RoleCodeEnum.DESIGNER.getCode()));
            assertThat(exception.getCode()).isEqualTo(ErrorCodeEnum.ORDER_MODIFY_FIELD_NOT_ALLOWED.getCode());
        }
        verifyNoInteractions(flowFacade, validator);
    }

    @Test
    void modifyOrderFull_rejectsDesignerDirectlyInDesignPhase() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setPhase(20);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        UserEntity designer = new UserEntity();
        designer.setRoleCode(com.yigongbao.common.enums.RoleCodeEnum.DESIGNER.getCode());
        when(userService.getById(1L)).thenReturn(designer);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> service.modifyOrderFull(7L, new OrderModifyFullDTO(), false, 1L, "设计师",
                            com.yigongbao.common.enums.RoleCodeEnum.DESIGNER.getCode()));
            assertThat(exception.getCode()).isEqualTo(ErrorCodeEnum.ORDER_MODIFY_FIELD_NOT_ALLOWED.getCode());
        }
        verifyNoInteractions(flowFacade, validator);
    }

    @Test
    void modifyOrderFull_rejectsNonBusinessNonAdminRole() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setPhase(10);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        UserEntity productionWorker = new UserEntity();
        productionWorker.setRoleCode(com.yigongbao.common.enums.RoleCodeEnum.PRODUCTION_WORKER.getCode());
        when(userService.getById(1L)).thenReturn(productionWorker);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> service.modifyOrderFull(7L, new OrderModifyFullDTO(), false, 1L, "生产员",
                            com.yigongbao.common.enums.RoleCodeEnum.PRODUCTION_WORKER.getCode()));
            assertThat(exception.getCode()).isEqualTo(ErrorCodeEnum.ORDER_MODIFY_FIELD_NOT_ALLOWED.getCode());
        }
    }

    @Test
    void modifyOrderFull_appliedDesignerApplicationCanChangeAllFields() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderCode("ORD-7");
        order.setPhase(20);
        order.setVersion(0);
        order.setPatientName("旧患者");
        order.setPatientGender(null);
        order.setPatientAge(20);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderMainMapper.updateById(order)).thenReturn(1);

        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setPatientName("新患者");
        dto.setPatientGender(null);
        dto.setPatientAge(20);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(99L);
            service.modifyOrderFull(7L, dto, true, 1L, "设计师", "designer");
        }

        assertThat(order.getPatientName()).isEqualTo("新患者");
        verify(orderMainMapper).updateById(order);
    }

    @Test
    void modifyOrderFull_rejectsOrderOutsideCurrentUsersDataScope() {
        doThrow(new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND))
                .when(dataScopeChecker).checkOrderAccess(7L,
                        com.yigongbao.common.enums.RoleCodeEnum.REGIONAL_MANAGER.getCode());

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> service.modifyOrderFull(7L, new OrderModifyFullDTO(), false, 1L, "区域管理员",
                            com.yigongbao.common.enums.RoleCodeEnum.REGIONAL_MANAGER.getCode()));
            assertThat(exception.getCode()).isEqualTo(ErrorCodeEnum.ORDER_NOT_FOUND.getCode());
        }
        verify(orderMainMapper, never()).selectByIdForUpdate(anyLong());
    }

    @Test
    void modifyOrderFull_whenHospitalChanges_shouldResolveDoctorInNewHospital() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderCode("ORD-7");
        order.setPhase(20);
        order.setVersion(0);
        order.setHospitalId(1L);
        order.setHospitalName("旧医院");
        order.setDoctorId(10L);
        order.setDoctorName("张三");
        order.setDoctorPhone("13800138000");
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderMainMapper.updateById(order)).thenReturn(1);
        OrgEntity newHospital = new OrgEntity();
        newHospital.setId(2L);
        newHospital.setOrgName("新医院");
        when(orgService.getById(2L)).thenReturn(newHospital);

        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setHospitalId(2L);
        dto.setDoctorId(10L);
        dto.setDoctorName("张三");
        dto.setDoctorPhone("13800138000");

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(99L);
            service.modifyOrderFull(7L, dto, true, 1L, "设计师", "designer");
        }

        verify(validator).validateAndFillForModify(order, 2L, 10L,
                "张三", "13800138000");
    }

    @Test
    void modifyOrderFull_rejectsWhenMainOrderUpdateAffectsNoRows() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderCode("ORD-7");
        order.setPhase(20);
        order.setVersion(0);
        order.setPatientName("旧患者");
        order.setPatientGender("12.1");
        order.setPatientAge(20);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderItemMapper.selectList(any())).thenReturn(java.util.List.of());
        when(orderFileMapper.selectList(any())).thenReturn(java.util.List.of());
        when(orderMainMapper.updateById(order)).thenReturn(0);

        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setPatientName("新患者");
        dto.setPatientGender("12.1");
        dto.setPatientAge(20);

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(99L);
            assertThatThrownBy(() -> service.modifyOrderFull(7L, dto, true, 1L, "业务员", "salesman"))
                    .isInstanceOf(BusinessException.class);
        }

        verify(orderMainMapper).updateById(order);
    }

    @Test
    void changingOnlyItemCategoryValidatesAndPersistsTheNewSelection() {
        var order = new OrderMainEntity();
        order.setId(7L);
        order.setPhase(10);
        order.setVersion(0);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderMainMapper.updateById(order)).thenReturn(1);
        var existing = new OrderItemEntity();
        existing.setId(11L);
        existing.setBodyPartId(1L);
        existing.setProjectId(196L);
        existing.setCategoryCode("13.2");
        when(orderItemMapper.selectList(any())).thenReturn(java.util.List.of(existing));
        when(orderItemMapper.updateById(any(OrderItemEntity.class))).thenReturn(1);
        var item = new com.yigongbao.module.order.dto.draft.OrderItemDraftItemDTO();
        item.setId(11L);
        item.setBodyPartId(1L);
        item.setProjectId(196L);
        item.setCategoryCode("13.1");
        var dto = new OrderModifyFullDTO();
        dto.setItems(java.util.List.of(item));
        try (var login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            service.modifyOrderFull(7L, dto, true, 1L, "管理员", "admin");
        }
        verify(validator).validateAndFillItemsForOrder(anyList(), eq(OrderDataValidator.ValidateMode.DIRECT));
        var updated = ArgumentCaptor.forClass(OrderItemEntity.class);
        verify(orderItemMapper).updateById(updated.capture());
        assertThat(updated.getValue().getCategoryCode()).isEqualTo("13.1");
    }

    @Test
    void editingHistoricalItemDescriptionPreservesItsCategorySnapshot() {
        var order = new OrderMainEntity();
        order.setId(7L);
        order.setPhase(10);
        order.setVersion(0);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderMainMapper.updateById(order)).thenReturn(1);
        var existing = new OrderItemEntity();
        existing.setId(11L);
        existing.setOrderId(7L);
        existing.setBodyPartId(1L);
        existing.setProjectId(196L);
        existing.setCategoryCode("13.2");
        existing.setCategoryName("历史导板");
        when(orderItemMapper.selectList(any())).thenReturn(java.util.List.of(existing));
        when(orderItemMapper.updateById(existing)).thenReturn(1);
        var item = new com.yigongbao.module.order.dto.draft.OrderItemDraftItemDTO();
        item.setId(11L);
        item.setBodyPartId(1L);
        item.setProjectId(196L);
        item.setProjectDesc("补充说明");
        var dto = new OrderModifyFullDTO();
        dto.setItems(java.util.List.of(item));

        try (var login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            service.modifyOrderFull(7L, dto, true, 1L, "管理员", "admin");
        }
        verify(validator, never()).validateAndFillItemsForOrder(anyList(), any());
        verify(orderItemMapper).updateById(existing);
        assertThat(existing.getCategoryName()).isEqualTo("历史导板");
        assertThat(existing.getProjectDesc()).isEqualTo("补充说明");
    }

    @Test
    void modifyOrderFull_rejectsWhenItemDeleteAffectsNoRows() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderCode("ORD-7");
        order.setPhase(10);
        order.setVersion(0);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        UserEntity admin = new UserEntity();
        admin.setRoleCode("admin");
        when(userService.getById(1L)).thenReturn(admin);

        OrderItemEntity oldItem = new OrderItemEntity();
        oldItem.setId(11L);
        oldItem.setOrderId(7L);
        when(orderItemMapper.selectList(any())).thenReturn(java.util.List.of(oldItem));
        when(orderItemMapper.deleteById(11L)).thenReturn(0);

        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setItems(java.util.List.of());

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            assertThatThrownBy(() -> service.modifyOrderFull(7L, dto, true, 1L, "管理员", "admin"))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo(ErrorCodeEnum.SYSTEM_ERROR.getCode());
        }
    }

    @Test
    void modifyOrderFull_logsOrderTypeEnumAndBusinessTypeDictionaryNames() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderCode("ORD-7");
        order.setPhase(10);
        order.setVersion(0);
        order.setOrderType(1);
        order.setBusinessType("11.1");
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderMainMapper.updateById(order)).thenReturn(1);

        DictVO oldBusinessType = new DictVO();
        oldBusinessType.setDictName("业务");
        DictVO newBusinessType = new DictVO();
        newBusinessType.setDictName("代理");
        when(dictService.getByDictCode("11.1")).thenReturn(oldBusinessType);
        when(dictService.getByDictCode("11.4")).thenReturn(newBusinessType);

        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setOrderType(2);
        dto.setBusinessType("11.4");

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            service.modifyOrderFull(7L, dto, true, 1L, "管理员", "admin");
        }

        ArgumentCaptor<OrderModificationLogEntity> captor = ArgumentCaptor.forClass(OrderModificationLogEntity.class);
        verify(logMapper).insert(captor.capture());
        OrderModificationLogEntity log = captor.getValue();
        assertThat(log.getOldValue()).contains("订单类型=医疗器械", "业务类型=业务")
                .doesNotContain("订单类型=1", "业务类型=11.1");
        assertThat(log.getNewValue()).contains("订单类型=非医疗器械", "业务类型=代理")
                .doesNotContain("订单类型=2", "业务类型=11.4");
    }

    @Test
    void modifyOrderFull_omittedImageCategoryRemainsUnchanged() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderCode("ORD-7");
        order.setPhase(10);
        order.setVersion(0);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderMainMapper.updateById(order)).thenReturn(1);

        OrderFileEntity dataFile = new OrderFileEntity();
        dataFile.setId(10L);
        dataFile.setFileId("data-old");
        dataFile.setFileCategory("10.1");
        OrderFileEntity reportFile = new OrderFileEntity();
        reportFile.setId(11L);
        reportFile.setFileId("report-old");
        reportFile.setFileCategory("10.2");
        when(orderFileMapper.selectList(any())).thenReturn(java.util.List.of(dataFile, reportFile));
        when(orderFileMapper.deleteById(10L)).thenReturn(1);

        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setImageDataFileIds(java.util.List.of());

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            service.modifyOrderFull(7L, dto, true, 1L, "管理员", "admin");
        }

        verify(orderFileMapper).deleteById(10L);
        verify(orderFileMapper, never()).deleteById(11L);
    }

    @Test
    void modifyOrderFull_replacesApprovalFilesWithoutTouchingImages() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderCode("ORD-7");
        order.setPhase(10);
        order.setVersion(0);
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderMainMapper.updateById(order)).thenReturn(1);

        OrderFileEntity approvalFile = new OrderFileEntity();
        approvalFile.setId(12L);
        approvalFile.setFileId("approval-old");
        approvalFile.setFileCategory("10.20");
        OrderFileEntity dataFile = new OrderFileEntity();
        dataFile.setId(10L);
        dataFile.setFileId("data-old");
        dataFile.setFileCategory("10.1");
        when(orderFileMapper.selectList(any())).thenReturn(java.util.List.of(approvalFile, dataFile));
        when(orderFileMapper.deleteById(12L)).thenReturn(1);
        when(orderFileMapper.insert(any(OrderFileEntity.class))).thenReturn(1);

        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setApprovalFileIds(java.util.List.of("approval-new"));

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            service.modifyOrderFull(7L, dto, true, 1L, "管理员", "admin");
        }

        verify(orderFileMapper).deleteById(12L);
        verify(orderFileMapper, never()).deleteById(10L);
        ArgumentCaptor<OrderFileEntity> captor = ArgumentCaptor.forClass(OrderFileEntity.class);
        verify(orderFileMapper).insert(captor.capture());
        assertThat(captor.getValue().getFileId()).isEqualTo("approval-new");
        assertThat(captor.getValue().getFileCategory()).isEqualTo("10.20");
    }

    @Test
    void modifyOrderFull_keepsOmittedScalarFieldsUnchanged() {
        OrderMainEntity order = new OrderMainEntity();
        order.setId(7L);
        order.setOrderCode("ORD-7");
        order.setPhase(10);
        order.setVersion(0);
        order.setPatientName("旧患者");
        order.setPatientGender("12.1");
        order.setPatientAge(44);
        order.setDoctorName("旧医生");
        order.setDoctorPhone("13800000000");
        when(orderMainMapper.selectByIdForUpdate(7L)).thenReturn(order);
        when(orderMainMapper.updateById(order)).thenReturn(1);

        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setPatientName("新患者");

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            service.modifyOrderFull(7L, dto, true, 1L, "管理员", "admin");
        }

        assertThat(order.getPatientName()).isEqualTo("新患者");
        assertThat(order.getPatientGender()).isEqualTo("12.1");
        assertThat(order.getPatientAge()).isEqualTo(44);
        assertThat(order.getDoctorName()).isEqualTo("旧医生");
        assertThat(order.getDoctorPhone()).isEqualTo("13800000000");
    }

    @Test
    void modifyOrderFull_rejectsBlankImageFileId() {
        OrderModifyFullDTO dto = new OrderModifyFullDTO();
        dto.setImageDataFileIds(java.util.Arrays.asList((String) null));

        assertThatThrownBy(() -> service.modifyOrderFull(7L, dto, true, 1L, "管理员", "admin"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("影像数据文件ID不能为空");
        verifyNoInteractions(orderMainMapper, orderFileMapper);
    }
}
