package com.yigongbao.module.design.helper;

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.constant.DictCodeConstants;
import com.yigongbao.common.constant.PhysicalDeliveryConstants;
import com.yigongbao.common.constant.ColumnConfigConstants;
import com.yigongbao.common.util.ColumnConfigMergeUtil;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.DataScopeTypeEnum;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.SystemConfigKeyEnum;
import com.yigongbao.common.enums.RoleCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.flow.enums.FlowPhaseEnum;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.design.vo.DesignColumnConfigVO;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.user.service.UserHospitalService;
import com.yigongbao.module.order.service.OrderMainService;
import com.yigongbao.module.system.dict.service.DictService;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 设计工单查询辅助组件
 * 封装数据权限过滤、排序白名单、字段翻译等公共逻辑
 *
 * @author hanjor
 * @date 2026-04-16
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DesignQueryHelper {

    private static final Set<String> FULL_DESIGN_READ_ROLES = Set.of(
            RoleCodeEnum.ADMIN.getCode(), RoleCodeEnum.COMPANY_ADMIN.getCode(),
            RoleCodeEnum.DESIGNER.getCode(), RoleCodeEnum.DESIGNER_MANAGER.getCode());

    // ==================== 排序白名单 ====================

    /**
     * 排序字段白名单：前端字段名 → Lambda 字段引用
     * 防止 SQL 注入；只允许白名单内的字段参与排序
     */
    private static final Map<String, SFunction<OrderMainEntity, ?>> SORT_FIELD_MAP;

    static {
        Map<String, SFunction<OrderMainEntity, ?>> map = new HashMap<>();
        map.put("createTime",           OrderMainEntity::getCreateTime);
        map.put("updateTime",           OrderMainEntity::getUpdateTime);
        map.put("orderCode",            OrderMainEntity::getPublicOrderCode);
        map.put("publicOrderCode",      OrderMainEntity::getPublicOrderCode);
        map.put("patientName",          OrderMainEntity::getPatientName);
        map.put("hospitalName",         OrderMainEntity::getHospitalName);
        map.put("status",               OrderMainEntity::getStatus);
        map.put("isUrgent",             OrderMainEntity::getIsUrgent);
        map.put("expectedDeliveryDate", OrderMainEntity::getExpectedDeliveryDate);
        map.put("designStartTime",      OrderMainEntity::getDesignStartTime);
        SORT_FIELD_MAP = Collections.unmodifiableMap(map);
    }

    /**
     * 设计阶段允许操作的状态白名单
     */
    private static final Set<FlowStatusEnum> ALLOWED_DESIGN_STATUSES = Set.of(
            FlowStatusEnum.DATA_AUDIT_PASSED,
            FlowStatusEnum.PENDING_DESIGN,
            FlowStatusEnum.DESIGN_IN_PROGRESS,
            FlowStatusEnum.DESIGN_COMPLETED
    );

    /**
     * 设计附件允许增量维护的状态。附件维护的状态范围不能直接复用
     * {@link #ALLOWED_DESIGN_STATUSES}，否则会把数据包、图纸、指令单等
     * 设计阶段操作一并放开到生产后阶段。
     */
    private static final Set<FlowStatusEnum> ALLOWED_DESIGN_ATTACHMENT_STATUSES = Set.of(
            FlowStatusEnum.DATA_AUDIT_PASSED,
            FlowStatusEnum.PENDING_DESIGN,
            FlowStatusEnum.DESIGN_IN_PROGRESS,
            FlowStatusEnum.DESIGN_COMPLETED,
            FlowStatusEnum.PENDING_PRINT,
            FlowStatusEnum.PRINTING,
            FlowStatusEnum.PRINT_COMPLETED,
            FlowStatusEnum.PRINT_FAILED,
            FlowStatusEnum.POST_PROCESSING,
            FlowStatusEnum.QC_IN_PROGRESS,
            FlowStatusEnum.QC_PASSED,
            FlowStatusEnum.QC_FAILED,
            FlowStatusEnum.REWORK,
            FlowStatusEnum.PACKING,
            FlowStatusEnum.PENDING_WAREHOUSE_IN,
            FlowStatusEnum.WAREHOUSED,
            FlowStatusEnum.WAREHOUSE_OUT,
            FlowStatusEnum.COMPLETED
    );

    private final UserService userService;
    private final ConfigService configService;
    private final DictService dictService;
    private final ObjectMapper objectMapper;
    private final OrderMainMapper orderMainMapper;
    private final UserHospitalService userHospitalService;
    private final OrderMainService orderMainService;

    // ==================== 当前用户 ====================

    /**
     * 获取当前登录用户ID，未登录返回 null
     *
     * @return 当前登录用户ID
     */
    public Long getCurrentUserId() {
        try {
            return StpUtil.getLoginIdAsLong();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 获取当前用户实体，未登录或用户不存在返回 null
     *
     * @return 当前用户实体
     */
    public UserEntity getCurrentUser() {
        Long userId = getCurrentUserId();
        if (userId == null) {
            return null;
        }
        return userService.getById(userId);
    }

    /**
     * 获取当前登录用户的加工中心ID
     *
     * @return 当前用户所属加工中心ID
     */
    public Long getCurrentUserCenterId() {
        Long userId = getCurrentUserId();
        if (userId == null) {
            return null;
        }
        UserEntity user = userService.getById(userId);
        return user != null ? user.getCenterId() : null;
    }

    // ==================== 数据权限 ====================

    /**
     * 校验当前用户是否有权查看指定订单（数据权限校验）
     * 用于查询类接口入口，防止越权查询他人工单数据
     *
     * @param orderId 订单ID
     * @throws BusinessException 无权限时抛出 FORBIDDEN；管理员及设计角色按订单列表规则全量可读
     */
    public void checkOrderReadable(Long orderId) {
        Long currentUserId = getCurrentUserId();
        UserEntity currentUser = getCurrentUser();
        if (currentUser != null && FULL_DESIGN_READ_ROLES.contains(currentUser.getRoleCode())) {
            return;
        }
        DataScopeTypeEnum scopeType = userHospitalService.getDataScopeType(currentUserId);
        LambdaQueryWrapper<OrderMainEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(OrderMainEntity::getId, orderId);
        buildDataScopeCondition(wrapper, currentUser, scopeType);
        if (orderMainMapper.selectCount(wrapper) == 0) {
            throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        }
    }

    /**
     * 根据数据范围类型向查询条件注入数据权限过滤
     * <p>
     * 设计工单按 designer_id 过滤，与订单列表按 create_by 过滤的语义不同：
     * - SELF：designer_id = 当前用户ID
     * - DEPT：designer_id IN (同部门所有用户ID)
     * - ORG：designer_id IN (同机构所有用户ID)
     * - HOSPITALS：降级为 SELF（设计师不按医院分配）
     * - ALL：不限制
     *
     * @param wrapper     查询条件构建器
     * @param currentUser 当前用户实体
     * @param scopeType   数据范围类型枚举
     */
    public void buildDataScopeCondition(LambdaQueryWrapper<OrderMainEntity> wrapper,
                                        UserEntity currentUser,
                                        DataScopeTypeEnum scopeType) {
        if (currentUser == null) {
            // 用户信息获取失败，兜底返回空列表
            log.warn("当前用户信息为空，数据权限过滤返回空列表");
            wrapper.apply("1 = 0");
            return;
        }
        Long currentUserId = currentUser.getId();

        switch (scopeType) {
            case SELF:
                // 仅看分配给自己的工单
                wrapper.eq(OrderMainEntity::getDesignerId, currentUserId);
                break;
            case DEPT:
                // 看同部门所有设计师的工单
                Long deptId = currentUser.getDeptId();
                if (deptId != null) {
                    List<Long> deptUserIds = userService.listUserIdsByDeptId(deptId);
                    if (deptUserIds.isEmpty()) {
                        log.warn("DEPT 范围下部门无成员，返回空列表，deptId={}", deptId);
                        wrapper.apply("1 = 0");
                    } else {
                        wrapper.in(OrderMainEntity::getDesignerId, deptUserIds);
                    }
                } else {
                    // 用户未配置部门，降级为 SELF
                    log.warn("DEPT 类型用户未配置部门，降级为 SELF，userId={}", currentUserId);
                    wrapper.eq(OrderMainEntity::getDesignerId, currentUserId);
                }
                break;
            case ORG:
                // 看同机构所有设计师的工单
                Long orgId = currentUser.getOrgId();
                if (orgId != null) {
                    List<Long> orgUserIds = userService.listUserIdsByOrgId(orgId);
                    if (orgUserIds.isEmpty()) {
                        log.warn("ORG 范围下机构无成员，返回空列表，orgId={}", orgId);
                        wrapper.apply("1 = 0");
                    } else {
                        wrapper.in(OrderMainEntity::getDesignerId, orgUserIds);
                    }
                } else {
                    log.warn("ORG 类型用户无所属机构，降级为 SELF，userId={}", currentUserId);
                    wrapper.eq(OrderMainEntity::getDesignerId, currentUserId);
                }
                break;
            case HOSPITALS:
                // 设计师不按医院分配，静默降级为 SELF
                log.info("HOSPITALS 数据范围降级为 SELF（设计工单不按医院分配），userId={}", currentUserId);
                wrapper.eq(OrderMainEntity::getDesignerId, currentUserId);
                break;
            case CENTER:
                // 设计阶段订单无 center_id，降级为 SELF
                log.info("CENTER 数据范围降级为 SELF（设计阶段订单无加工中心），userId={}", currentUserId);
                wrapper.eq(OrderMainEntity::getDesignerId, currentUserId);
                break;
            case ALL:
                // 不做任何限制
                break;
        }
    }

    // ==================== 排序 ====================

    /**
     * 向查询条件追加动态排序
     * <p>
     * sortField 不在白名单时静默降级为 createTime，记录 warn 日志（防 SQL 注入）
     *
     * @param wrapper   查询条件构建器
     * @param sortField 前端传入的排序字段名，可为 null
     * @param sortOrder 前端传入的排序方向 "ASC"/"DESC"，可为 null
     */
    public void applySort(LambdaQueryWrapper<OrderMainEntity> wrapper,
                          String sortField,
                          String sortOrder) {
        SFunction<OrderMainEntity, ?> column = null;
        if (StrUtil.isNotBlank(sortField)) {
            column = SORT_FIELD_MAP.get(sortField);
            if (column == null) {
                log.warn("不支持的排序字段，已降级为默认排序，sortField={}", sortField);
            }
        }
        // sortField 为空或不在白名单中时降级为 createTime
        if (column == null) {
            column = OrderMainEntity::getCreateTime;
        }
        if ("ASC".equalsIgnoreCase(sortOrder)) {
            wrapper.orderByAsc(column);
        } else {
            wrapper.orderByDesc(column);
        }
    }

    // ==================== 列配置 ====================

    /**
     * 获取当前用户的列配置（用户个人配置 > 系统默认配置）
     *
     * @return 设计列配置 VO
     */
    public DesignColumnConfigVO getColumnConfig() {
        Long currentUserId = getCurrentUserId();
        if (currentUserId != null) {
            UserEntity user = userService.getById(currentUserId);
            if (user != null && StrUtil.isNotBlank(user.getDesignColumnSettings())) {
                try {
                    DesignColumnConfigVO config = objectMapper.readValue(user.getDesignColumnSettings(), DesignColumnConfigVO.class);
                    if (config != null && Integer.valueOf(ColumnConfigConstants.CURRENT_VERSION).equals(config.getVersion())) {
                        return config;
                    }
                    DesignColumnConfigVO merged = mergeWithDefault(config, getSystemDefaultColumnConfig());
                    persistMigratedConfig(user.getId(), user.getDesignColumnSettings(), merged);
                    return merged;
                } catch (JsonProcessingException e) {
                    log.warn("解析用户设计列配置失败，降级为系统默认，userId={}", currentUserId, e);
                }
            }
        }
        return getSystemDefaultColumnConfig();
    }

    /**
     * 获取系统默认列配置
     *
     * @return 系统列配置 VO，配置为空或解析失败返回 null
     */
    public DesignColumnConfigVO getSystemDefaultColumnConfig() {
        String configJson = configService.getConfigValue(SystemConfigKeyEnum.DESIGN_COLUMN_CONFIG.getKey());
        if (StrUtil.isBlank(configJson)) {
            log.warn("系统默认设计列配置为空");
            return null;
        }
        try {
            DesignColumnConfigVO config = objectMapper.readValue(configJson, DesignColumnConfigVO.class);
            return config;
        } catch (JsonProcessingException e) {
            log.error("解析系统设计列配置失败", e);
            return null;
        }
    }

    public DesignColumnConfigVO mergeWithDefault(DesignColumnConfigVO userConfig, DesignColumnConfigVO defaultConfig) {
        if (defaultConfig == null) return userConfig;
        if (userConfig == null) return defaultConfig;
        userConfig.setColumns(ColumnConfigMergeUtil.mergeMissingColumns(
                userConfig.getColumns(), defaultConfig.getColumns(),
                DesignColumnConfigVO.ColumnItemVO::getField,
                column -> {
                    DesignColumnConfigVO.ColumnItemVO copy = new DesignColumnConfigVO.ColumnItemVO();
                    copy.extensions().putAll(column.extensions());
                    copy.setField(column.getField());
                    copy.setLabel(column.getLabel());
                    copy.setVisible(column.getVisible());
                    copy.setSort(column.getSort());
                    copy.setWidth(column.getWidth());
                    copy.setFixed(column.getFixed());
                    return copy;
                },
                DesignColumnConfigVO.ColumnItemVO::getSort,
                (column, sort) -> { column.setSort(sort); return column; }));
        userConfig.setVersion(ColumnConfigConstants.CURRENT_VERSION);
        return userConfig;
    }

    private void persistMigratedConfig(Long userId, String originalJson, DesignColumnConfigVO config) {
        if (userId == null || config == null) return;
        try {
            String migratedJson = objectMapper.writeValueAsString(config);
            userService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<UserEntity>()
                    .eq(UserEntity::getId, userId)
                    .eq(UserEntity::getDesignColumnSettings, originalJson)
                    .set(UserEntity::getDesignColumnSettings, migratedJson));
        } catch (Exception e) {
            log.warn("回写升级后的设计列配置失败，userId={}", userId, e);
        }
    }

    // ==================== 展示字段翻译 ====================

    /**
     * 将订单类型数字值翻译为中文名称
     *
     * @param orderType 1=医疗器械，2=非医疗器械
     * @return 中文名称
     */
    public String getOrderTypeName(Integer orderType) {
        if (orderType == null) return null;
        return switch (orderType) {
            case 1 -> "医疗器械";
            case 2 -> "非医疗器械";
            default -> null;
        };
    }

    /**
     * 将实体交付标识翻译为中文名称
     *
     * @param needsPhysicalDelivery 0=否，1=是，2=异地打印
     * @return 中文名称
     */
    public String getNeedsPhysicalDeliveryName(Integer needsPhysicalDelivery) {
        if (needsPhysicalDelivery == null) return null;
        return switch (needsPhysicalDelivery) {
            case PhysicalDeliveryConstants.NO_PHYSICAL_DELIVERY -> "否";
            case PhysicalDeliveryConstants.NEEDS_PHYSICAL_DELIVERY -> "是";
            case PhysicalDeliveryConstants.REMOTE_PRINTING -> "异地打印";
            default -> null;
        };
    }

    /**
     * 将性别字典码翻译为中文名称
     *
     * @param gender 性别字典码（10.1=男，10.2=女）
     * @return 中文名称
     */
    public String getGenderName(String gender) {
        if (StrUtil.isBlank(gender)) return null;
        return switch (gender) {
            case DictCodeConstants.PATIENT_GENDER_MALE -> "男";
            case DictCodeConstants.PATIENT_GENDER_FEMALE -> "女";
            default -> null;
        };
    }

    /**
     * 通过字典服务将业务类型字典码翻译为字典名称
     *
     * @param dictCode 字典码
     * @return 字典名称
     */
    public String getDictName(String dictCode) {
        if (StrUtil.isBlank(dictCode)) return null;
        var dict = dictService.getByDictCode(dictCode);
        return dict != null ? dict.getDictName() : null;
    }

    /**
     * 将阶段值翻译为阶段中文名称
     *
     * @param phase 阶段值
     * @return 阶段名称
     */
    public String getPhaseName(Integer phase) {
        FlowPhaseEnum phaseEnum = FlowPhaseEnum.getByValue(phase);
        return phaseEnum != null ? phaseEnum.getName() : null;
    }

    /**
     * 将状态值翻译为状态中文名称
     *
     * @param status 状态值
     * @return 状态名称
     */
    public String getStatusName(Integer status) {
        FlowStatusEnum statusEnum = FlowStatusEnum.getByValue(status);
        return statusEnum != null ? statusEnum.getName() : null;
    }

    // ==================== 设计阶段公共校验 ====================

    /**
     * 校验订单存在且处于可操作的设计阶段
     * 允许的状态：数据审核通过、待设计、设计中、设计完成、设计审核不通过
     */
    public OrderMainEntity checkDesignPhase(Long orderId) {
        OrderMainEntity order = orderMainService.getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }
        FlowStatusEnum status = FlowStatusEnum.getByValue(order.getStatus());
        if (status == null || !ALLOWED_DESIGN_STATUSES.contains(status)) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED);
        }
        return order;
    }

    /**
     * 校验订单处于允许增量维护设计模型和设计报告的状态。
     * 已取消订单不在白名单内；其他设计完成后的流程状态仍允许附件维护。
     */
    public OrderMainEntity checkDesignAttachmentMutation(Long orderId) {
        OrderMainEntity order = orderMainService.getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }
        FlowStatusEnum status = FlowStatusEnum.getByValue(order.getStatus());
        if (status == null || !ALLOWED_DESIGN_ATTACHMENT_STATUSES.contains(status)) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED);
        }
        return order;
    }

    /**
     * 校验当前用户是该订单的指定设计师（仅对 designer 角色生效）
     * 设计师管理员、系统管理员、超管等角色跳过本人校验。
     */
    public void checkIsAssignedDesigner(OrderMainEntity order) {
        if (!StpUtil.hasPermission("design:EditFile")) {
            Long currentUserId = StpUtil.getLoginIdAsLong();
            if (!currentUserId.equals(order.getDesignerId())) {
                throw new BusinessException(ErrorCodeEnum.DESIGN_OPERATOR_NOT_ALLOWED);
            }
        }
    }
}
