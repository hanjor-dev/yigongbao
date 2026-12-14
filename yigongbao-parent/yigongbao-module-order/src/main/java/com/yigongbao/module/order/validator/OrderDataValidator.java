package com.yigongbao.module.order.validator;

import cn.hutool.core.util.StrUtil;
import com.yigongbao.common.constant.StatusConstants;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.DataScopeTypeEnum;
import com.yigongbao.common.enums.SystemConfigKeyEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.basic.bodyPart.service.BodyPartService;
import com.yigongbao.module.basic.bodyPart.vo.BodyPartDetailVO;
import com.yigongbao.module.system.doctor.dto.QuickAddDoctorDTO;
import com.yigongbao.module.system.doctor.service.DoctorService;
import com.yigongbao.module.system.doctor.vo.DoctorVO;
import com.yigongbao.module.system.user.service.UserService;
import com.yigongbao.module.basic.rebuildProject.service.RebuildProjectService;
import com.yigongbao.module.basic.rebuildProject.vo.RebuildProjectDetailVO;
import com.yigongbao.module.order.entity.OrderItemEntity;
import com.yigongbao.module.order.entity.OrderDraftEntity;
import com.yigongbao.module.order.entity.OrderItemDraftEntity;
import com.yigongbao.module.basic.hospitalDept.service.HospitalDeptService;
import com.yigongbao.module.basic.hospitalDept.vo.HospitalDeptVO;
import com.yigongbao.module.system.org.entity.OrgEntity;
import com.yigongbao.module.system.org.service.OrgService;
import com.yigongbao.module.system.user.service.UserHospitalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * 订单数据校验器
 * 统一管理订单/草稿创建时的关联数据校验逻辑
 *
 * 【校验模式说明】
 * - DRAFT: 仅校验已填写的字段（用于草稿保存，允许不完整数据）
 * - DIRECT/SUBMIT: 全量校验所有字段（用于正式订单创建）
 *
 * 【设计原则】
 * - 所有 Name 字段强制使用数据库查询结果覆盖，不信任前端传入值
 * - 仅 ID 已填写的字段才参与校验，ID 为空时跳过
 * - 禁用状态的数据视为不存在，抛出对应错误
 *
 * @author hanjor
 * @date 2026-04-03
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OrderDataValidator {

    public static Integer resolveProvideUdi(Integer effectiveOrderType, Integer requested, Integer previous) {
        if (requested != null && (requested < 0 || requested > 1)) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "提供UDI码只能为0或1");
        }
        if (!Integer.valueOf(1).equals(effectiveOrderType)) {
            return 0;
        }
        return requested != null ? requested : (Integer.valueOf(1).equals(previous) ? 1 : 0);
    }

    private final OrgService orgService;
    private final UserService userService;
    private final DoctorService doctorService;
    private final BodyPartService bodyPartService;
    private final RebuildProjectService rebuildProjectService;
    private final UserHospitalService userHospitalService;
    private final ConfigService configService;
    private final HospitalDeptService hospitalDeptService;

    /**
     * 校验模式
     */
    public enum ValidateMode {
        /**
         * 仅校验已填写的字段（草稿保存）
         */
        DRAFT,
        /**
         * 全量校验（直提创建正式订单）
         */
        DIRECT,
        /**
         * 全量校验（草稿转正式订单）
         */
        SUBMIT
    }

    // ==================== 主表校验 ====================

    /**
     * 校验并填充草稿主表的关联数据
     * 根据模式决定校验范围，所有 Name 字段强制使用数据库查询结果覆盖
     *
     * 【医生处理逻辑】
     * - doctorId 有值：查询医生表，覆盖 doctorName + doctorPhone
     * - doctorId 为空 + doctorName 有值：调用 quickAdd 创建/获取医生，填充 doctorId + doctorName + doctorPhone
     * - doctorId 为空 + doctorName 为空：跳过（医生非必填）
     *
     * @param entity     草稿实体（待填充 Name）
     * @param orgId      机构ID
     * @param hospitalId 医院ID
     * @param doctorId   医生ID
     * @param doctorName 医生姓名（快速创建时传入）
     * @param doctorPhone 医生电话（快速创建时传入）
     * @param creatorId  提单人ID（用于快速创建医生时的业务员关联）
     * @param mode       校验模式
     */
    public void validateAndFillMaster(OrderDraftEntity entity,
            Long orgId, Long hospitalId, Long hospitalDeptId,
            Long doctorId, String doctorName, String doctorPhone, Long creatorId,
            ValidateMode mode) {
        boolean required = (mode != ValidateMode.DRAFT);
        // 校验机构
        OrgEntity org = lookupOrg(orgId, required);
        if (org != null) {
            entity.setOrgName(org.getOrgName());
        }
        // 校验医院（用 OrgService 替代已删除的 HospitalService，含权限校验）
        OrgEntity hospital = lookupHospitalOrg(hospitalId, required);
        if (hospital != null) {
            entity.setHospitalName(hospital.getOrgName());
        }
        if (required && hospitalId != null) {
            validateHospitalScope(creatorId, hospitalId);
        }
        // 校验科室并覆盖科室名称（不信任前端传入值）
        HospitalDeptVO dept = lookupDept(hospitalDeptId, false);
        if (dept != null) {
            entity.setHospitalDeptId(hospitalDeptId);
            entity.setHospitalDeptName(dept.getHospitalDeptName());
        }
        // 校验并填充医生（支持 quickAdd）
        applyDoctorInfo(entity::setDoctorId, entity::setDoctorName, entity::setDoctorPhone,
                doctorId, doctorName, doctorPhone, hospitalId, creatorId);
    }

    /**
     * 校验并填充订单主表的关联数据（OrderMainEntity 版本）
     *
     * 【地区字段】hospitalName/areaId/areaName/fullAreaName 全部从医院表读取覆盖
     *
     * 【医生处理逻辑】
     * - doctorId 有值：查询医生表，覆盖 doctorName + doctorPhone
     * - doctorId 为空 + doctorName 有值：调用 quickAdd 创建/获取医生，填充 doctorId + doctorName + doctorPhone
     * - doctorId 为空 + doctorName 为空：跳过（医生非必填）
     *
     * @param entity     订单主表实体（待填充 Name）
     * @param orgId      机构ID
     * @param hospitalId 医院ID
     * @param doctorId   医生ID
     * @param doctorName 医生姓名（快速创建时传入）
     * @param doctorPhone 医生电话（快速创建时传入）
     * @param creatorId  提单人ID
     * @param mode       校验模式
     */
    public void validateAndFillMasterForOrder(OrderMainEntity entity,
            Long orgId, Long hospitalId, Long hospitalDeptId,
            Long doctorId, String doctorName, String doctorPhone, Long creatorId,
            ValidateMode mode) {
        boolean required = (mode != ValidateMode.DRAFT);
        // 校验机构
        OrgEntity org = lookupOrg(orgId, required);
        if (org != null) {
            entity.setOrgName(org.getOrgName());
        }
        // 校验医院（用 OrgService），并覆盖地区冗余字段
        OrgEntity hospital = lookupHospitalOrg(hospitalId, required);
        if (hospital != null) {
            entity.setHospitalName(hospital.getOrgName());
            entity.setAreaId(hospital.getAreaId());
            entity.setAreaName(hospital.getAreaName());
        }
        if (required && hospitalId != null) {
            validateHospitalScope(creatorId, hospitalId);
        }
        // 校验科室并覆盖科室名称（不信任前端传入值）
        HospitalDeptVO dept = lookupDept(hospitalDeptId, false);
        if (dept != null) {
            entity.setHospitalDeptId(hospitalDeptId);
            entity.setHospitalDeptName(dept.getHospitalDeptName());
        }
        // 校验并填充医生（支持 quickAdd）
        applyDoctorInfo(entity::setDoctorId, entity::setDoctorName, entity::setDoctorPhone,
                doctorId, doctorName, doctorPhone, hospitalId, creatorId);
    }

    /**
     * 校验并填充订单明细的关联数据（OrderItemEntity 版本）
     * bodyPartName 从 body_part 表读取覆盖，projectName/estimatedHours/projectDesc 从 rebuild_project 表读取覆盖
     *
     * @param entities 订单明细列表（待填充 Name）
     * @param mode     校验模式
     */
    public void validateAndFillItemsForOrder(List<OrderItemEntity> entities, ValidateMode mode) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        boolean required = (mode != ValidateMode.DRAFT);
        for (OrderItemEntity item : entities) {
            validateAndFillBodyPartForOrder(item, required);
            validateAndFillProjectForOrder(item, required);
        }
    }

    private void validateAndFillBodyPartForOrder(OrderItemEntity item, boolean required) {
        if (item.getBodyPartId() == null) {
            if (required) {
                throw new BusinessException(ErrorCodeEnum.ORDER_BODY_PART_REQUIRED);
            }
            return;
        }
        BodyPartDetailVO bodyPart = bodyPartService.getDetailById(item.getBodyPartId());
        if (bodyPart == null) {
            log.warn("部位不存在，bodyPartId={}", item.getBodyPartId());
            throw new BusinessException(ErrorCodeEnum.BODY_PART_NOT_FOUND);
        }
        if (bodyPart.getStatus() != null && bodyPart.getStatus().equals(StatusConstants.DISABLED)) {
            log.warn("部位已禁用，bodyPartId={}", item.getBodyPartId());
            throw new BusinessException(ErrorCodeEnum.ORDER_BODY_PART_DISABLED);
        }
        // 强制覆盖，不信任前端传入值
        item.setBodyPartName(bodyPart.getName());
    }

    private void validateAndFillProjectForOrder(OrderItemEntity item, boolean required) {
        if (item.getProjectId() == null) {
            if (required) {
                throw new BusinessException(ErrorCodeEnum.ORDER_PROJECT_REQUIRED);
            }
            return;
        }
        RebuildProjectDetailVO project = rebuildProjectService.getDetailById(item.getProjectId());
        if (project == null) {
            log.warn("重建项目不存在，projectId={}", item.getProjectId());
            throw new BusinessException(ErrorCodeEnum.REBUILD_PROJECT_NOT_FOUND);
        }
        if (project.getStatus() != null && project.getStatus().equals(StatusConstants.DISABLED)) {
            log.warn("重建项目已禁用，projectId={}", item.getProjectId());
            throw new BusinessException(ErrorCodeEnum.ORDER_PROJECT_DISABLED);
        }
        if (StrUtil.isBlank(project.getCategoryCode())) {
            log.error("重建项目分类编码为空，projectId={}", item.getProjectId());
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "重建项目分类不能为空");
        }
        validateProjectSelection(item.getBodyPartId(), item.getCategoryCode(), project);
        String categoryName = project.getCategoryName();
        String dictionaryCategoryName;
        try {
            dictionaryCategoryName = rebuildProjectService.getCategoryNameByCode(project.getCategoryCode());
        } catch (Exception e) {
            log.error("查询重建项目分类名称异常，projectId={}, categoryCode={}",
                    item.getProjectId(), project.getCategoryCode(), e);
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR, "重建项目分类配置异常");
        }
        if (StrUtil.isBlank(dictionaryCategoryName)) {
            log.error("重建项目分类编码无有效字典项，projectId={}, categoryCode={}",
                    item.getProjectId(), project.getCategoryCode());
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR, "重建项目分类配置异常");
        }
        if (StrUtil.isBlank(categoryName)) {
            categoryName = dictionaryCategoryName;
        }
        // 强制覆盖，不信任前端传入值
        item.setProjectName(project.getName());
        item.setCategoryCode(project.getCategoryCode());
        item.setCategoryName(categoryName);
        item.setProjectEstimatedHours(project.getEstimatedHours());
        // projectDesc 是可编辑字段：用户未填写时才使用主数据默认值
        if (item.getProjectDesc() == null) {
            item.setProjectDesc(project.getDescription());
        }
    }

    private void validateProjectSelection(Long bodyPartId, String selectedCategory, RebuildProjectDetailVO project) {
        if (project.getParentId() != null && project.getParentId() != 0L) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "请选择可下单的根项目");
        }
        if (!Objects.equals(bodyPartId, project.getBodyPartId())) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "重建项目「" + project.getName() + "」不属于所选部位");
        }
        if (StrUtil.isNotBlank(selectedCategory) && !selectedCategory.equals(project.getCategoryCode())) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "重建项目「" + project.getName() + "」与所选分类不符，请重新选择");
        }
        if (!bodyPartService.isCategoryAllowed(bodyPartId, project.getCategoryCode())) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "所选部位未开放重建项目「" + project.getName() + "」的分类，请重新选择");
        }
    }

    // ==================== 明细校验（草稿版本）====================

    /**
     * 校验并填充草稿明细的关联数据
     *
     * @param entities 明细实体列表（待填充 Name）
     * @param mode     校验模式
     */
    public void validateAndFillItems(List<OrderItemDraftEntity> entities, ValidateMode mode) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        boolean required = (mode != ValidateMode.DRAFT);
        for (OrderItemDraftEntity item : entities) {
            validateAndFillBodyPart(item, required);
            validateAndFillProject(item, required);
        }
    }

    private void validateAndFillBodyPart(OrderItemDraftEntity item, boolean required) {
        if (item.getBodyPartId() == null) {
            if (required) {
                throw new BusinessException(ErrorCodeEnum.ORDER_BODY_PART_REQUIRED);
            }
            return;
        }
        BodyPartDetailVO bodyPart = bodyPartService.getDetailById(item.getBodyPartId());
        if (bodyPart == null) {
            log.warn("部位不存在，bodyPartId={}", item.getBodyPartId());
            throw new BusinessException(ErrorCodeEnum.BODY_PART_NOT_FOUND);
        }
        if (bodyPart.getStatus() != null && bodyPart.getStatus().equals(StatusConstants.DISABLED)) {
            log.warn("部位已禁用，bodyPartId={}", item.getBodyPartId());
            throw new BusinessException(ErrorCodeEnum.ORDER_BODY_PART_DISABLED);
        }
        // 强制覆盖，不信任前端传入值
        item.setBodyPartName(bodyPart.getName());
    }

    private void validateAndFillProject(OrderItemDraftEntity item, boolean required) {
        if (item.getProjectId() == null) {
            if (required) {
                throw new BusinessException(ErrorCodeEnum.ORDER_PROJECT_REQUIRED);
            }
            return;
        }
        RebuildProjectDetailVO project = rebuildProjectService.getDetailById(item.getProjectId());
        if (project == null) {
            log.warn("重建项目不存在，projectId={}", item.getProjectId());
            throw new BusinessException(ErrorCodeEnum.REBUILD_PROJECT_NOT_FOUND);
        }
        if (project.getStatus() != null && project.getStatus().equals(StatusConstants.DISABLED)) {
            log.warn("重建项目已禁用，projectId={}", item.getProjectId());
            throw new BusinessException(ErrorCodeEnum.ORDER_PROJECT_DISABLED);
        }
        if (item.getBodyPartId() != null) {
            validateProjectSelection(item.getBodyPartId(), item.getCategoryCode(), project);
        }
        item.setProjectName(project.getName());
        item.setCategoryCode(project.getCategoryCode());
        item.setCategoryName(project.getCategoryName());
        item.setProjectEstimatedHours(project.getEstimatedHours());
        // projectDesc 是可编辑字段：用户未填写时才使用主数据默认值
        if (item.getProjectDesc() == null) {
            item.setProjectDesc(project.getDescription());
        }
    }

    /**
     * 校验并填充订单修改时的医院/科室/医生冗余字段（修改执行专用）
     *
     * 【与 validateAndFillMasterForOrder 的区别】
     * - 不校验 org、不校验医院权限范围（修改时无需重新校验提单机构）
     * - 仅处理前端实际传入（非 null）的字段，null 表示本次不修改该项
     * - hospitalId 有值：校验存在/启用，并同步 hospitalName + 地区冗余字段
     * - deptId 有值：校验存在/启用，并同步 deptName
     * - 医生字段：走 applyDoctorInfo 统一逻辑（支持 quickAdd）
     *
     * @param entity      订单主表实体（直接修改字段）
     * @param hospitalId  新医院ID（null 表示不改）
     * @param doctorId    新医生ID（null 表示不选已有医生）
     * @param doctorName  新医生姓名（doctorId 为 null 时触发 quickAdd）
     * @param doctorPhone 新医生电话
     */
    public void validateAndFillForModify(OrderMainEntity entity,
            Long hospitalId,
            Long doctorId, String doctorName, String doctorPhone) {
        // 校验医院并同步冗余字段
        if (hospitalId != null) {
            OrgEntity hospital = lookupHospitalOrg(hospitalId, true);
            entity.setHospitalName(hospital.getOrgName());
            entity.setAreaId(hospital.getAreaId());
            entity.setAreaName(hospital.getAreaName());
        }
        // 校验并填充医生（支持 quickAdd，hospitalId 取实体上的最新值）
        Long effectiveHospitalId = hospitalId != null ? hospitalId : entity.getHospitalId();
        applyDoctorInfo(entity::setDoctorId, entity::setDoctorName, entity::setDoctorPhone,
                doctorId, doctorName, doctorPhone, effectiveHospitalId, null);
    }

    /**
     * 校验草稿中已填写的部位/项目是否仍然有效（草稿模式下的数据新鲜度校验）
     * 与 validateAndFillItems 不同：本方法只检查"已填写 ID"的有效性，不强制要求字段必填
     *
     * @param entities 明细实体列表
     */
    public void validateItemsForDraft(List<OrderItemDraftEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        for (OrderItemDraftEntity item : entities) {
            validateAndFillBodyPart(item, false);
            validateAndFillProject(item, false);
        }
    }

    // ==================== 共享查找辅助方法 ====================

    /**
     * 查找并校验机构
     *
     * @param orgId    机构ID
     * @param required 是否必填
     * @return 机构实体，orgId 为 null 且 required=false 时返回 null
     */
    private OrgEntity lookupOrg(Long orgId, boolean required) {
        if (orgId == null) {
            if (required) {
                throw new BusinessException(ErrorCodeEnum.ORG_NOT_FOUND);
            }
            return null;
        }
        OrgEntity org = orgService.getById(orgId);
        if (org == null) {
            log.warn("机构不存在，orgId={}", orgId);
            throw new BusinessException(ErrorCodeEnum.ORG_NOT_FOUND);
        }
        if (org.getStatus() != null && org.getStatus().equals(StatusConstants.DISABLED)) {
            log.warn("机构已禁用，orgId={}", orgId);
            throw new BusinessException(ErrorCodeEnum.ORG_DISABLED);
        }
        return org;
    }

    /**
     * 查找并校验医院（通过 OrgService，替代已删除的 HospitalService）
     *
     * @param hospitalId 医院ID（对应 sys_org 中 org_type="1.3" 的机构）
     * @param required   是否必填
     * @return OrgEntity，hospitalId 为 null 且 required=false 时返回 null
     */
    private OrgEntity lookupHospitalOrg(Long hospitalId, boolean required) {
        if (hospitalId == null) {
            if (required) {
                throw new BusinessException(ErrorCodeEnum.HOSPITAL_NOT_FOUND);
            }
            return null;
        }
        OrgEntity org = orgService.getById(hospitalId);
        if (org == null) {
            log.warn("医院不存在，hospitalId={}", hospitalId);
            throw new BusinessException(ErrorCodeEnum.HOSPITAL_NOT_FOUND);
        }
        if (org.getStatus() != null && org.getStatus().equals(StatusConstants.DISABLED)) {
            log.warn("医院已禁用，hospitalId={}", hospitalId);
            throw new BusinessException(ErrorCodeEnum.HOSPITAL_DISABLED);
        }
        return org;
    }

    /**
     * 校验订单类型与机构资质是否匹配
     * qualification_type=2（非医疗器械资质）时，orderType 必须为 2
     *
     * @param userId    用户ID
     * @param orderType 订单类型（1=医疗器械，2=非医疗器械）
     */
    public void validateOrderType(Long userId, Integer orderType) {
        if (userId == null || orderType == null) {
            return;
        }
        com.yigongbao.module.system.user.entity.UserEntity user = userService.getById(userId);
        if (user == null || user.getOrgId() == null) {
            return;
        }
        OrgEntity org = orgService.getById(user.getOrgId());
        if (org == null) {
            return;
        }
        // qualification_type=2 表示仅支持非医疗器械订单
        if (Integer.valueOf(2).equals(org.getQualificationType()) && !Integer.valueOf(2).equals(orderType)) {
            log.warn("机构资质不支持该订单类型，userId={}, orgId={}, qualificationType={}, orderType={}",
                    userId, org.getId(), org.getQualificationType(), orderType);
            throw new BusinessException(ErrorCodeEnum.ORG_QUALIFICATION_LIMIT);
        }
    }

    /**
     * 查找并校验科室
     */
    private HospitalDeptVO lookupDept(Long deptId, boolean required) {
        if (deptId == null) {
            if (required) {
                throw new BusinessException(ErrorCodeEnum.HOSPITAL_DEPT_NOT_FOUND);
            }
            return null;
        }
        HospitalDeptVO dept = hospitalDeptService.getById(deptId);
        if (dept == null) {
            log.warn("科室不存在，deptId={}", deptId);
            throw new BusinessException(ErrorCodeEnum.HOSPITAL_DEPT_NOT_FOUND);
        }
        if (dept.getStatus() != null && dept.getStatus().equals(StatusConstants.DISABLED)) {
            log.warn("科室已禁用，deptId={}", deptId);
            throw new BusinessException(ErrorCodeEnum.HOSPITAL_DEPT_NOT_FOUND);
        }
        return dept;
    }

    /**
     * 校验并应用医生信息到实体
     *
     * 【处理逻辑】
     * - doctorId 有值：查询医生表，覆盖 doctorName + doctorPhone
     * - doctorId 为空 + doctorName 有值：快速创建/获取医生，填充 doctorId + doctorName + doctorPhone
     * - doctorId 为空 + doctorName 为空：跳过（医生非必填）
     *
     * @param setDoctorId    实体的 setDoctorId 方法引用
     * @param setDoctorName  实体的 setDoctorName 方法引用
     * @param setDoctorPhone 实体的 setDoctorPhone 方法引用
     */
    private void applyDoctorInfo(java.util.function.Consumer<Long> setDoctorId,
            java.util.function.Consumer<String> setDoctorName,
            java.util.function.Consumer<String> setDoctorPhone,
            Long doctorId, String doctorName, String doctorPhone,
            Long hospitalId, Long creatorId) {
        if (StrUtil.isNotBlank(doctorName)) {
            // 医生业务唯一键为医院+姓名。doctorId 仅是前端选择提示，可能因手工改名而过期。
            if (hospitalId == null) {
                log.debug("快速创建医生跳过：hospitalId 为空，doctorName={}", doctorName);
                return;
            }
            QuickAddDoctorDTO dto = new QuickAddDoctorDTO();
            dto.setDoctorName(doctorName);
            dto.setDoctorPhone(doctorPhone);
            dto.setHospitalId(hospitalId);
            DoctorVO doctor = doctorService.quickAdd(dto);
            if (doctor.getStatus() != null && doctor.getStatus().equals(StatusConstants.DISABLED)) {
                log.warn("医生已禁用，doctorId={}", doctor.getId());
                throw new BusinessException(ErrorCodeEnum.DOCTOR_DISABLED);
            }
            if (doctorId != null && !doctorId.equals(doctor.getId())) {
                log.warn("医生ID与医院姓名不一致，已重新关联: submittedDoctorId={}, resolvedDoctorId={}, hospitalId={}, doctorName={}",
                        doctorId, doctor.getId(), hospitalId, doctorName);
            }
            setDoctorId.accept(doctor.getId());
            setDoctorName.accept(doctor.getDoctorName());
            setDoctorPhone.accept(doctor.getDoctorPhone());
        } else if (doctorName == null && doctorId != null) {
            // 兼容未提交 doctorName、仅提交 doctorId 的旧调用方；显式空字符串表示清空医生。
            DoctorVO doctor = doctorService.getById(doctorId);
            if (doctor == null) {
                log.warn("医生不存在，doctorId={}", doctorId);
                throw new BusinessException(ErrorCodeEnum.DOCTOR_NOT_FOUND);
            }
            if (doctor.getStatus() != null && doctor.getStatus().equals(StatusConstants.DISABLED)) {
                log.warn("医生已禁用，doctorId={}", doctorId);
                throw new BusinessException(ErrorCodeEnum.DOCTOR_DISABLED);
            }
            if (hospitalId != null && !hospitalId.equals(doctor.getHospitalId())) {
                throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "所选医生不属于当前医院");
            }
            setDoctorId.accept(doctor.getId());
            setDoctorName.accept(doctor.getDoctorName());
            setDoctorPhone.accept(doctor.getDoctorPhone());
        } else {
            // 医生为可选信息；修改申请明确清空时，不能保留订单上的旧关联。
            setDoctorId.accept(null);
            setDoctorName.accept(null);
            setDoctorPhone.accept(null);
        }
        // 场景 C：医生字段全空，跳过（医生非必填）
    }

    /**
     * 校验用户是否有权限操作指定医院
     *
     * @param userId     用户ID（可为 null，跳过校验）
     * @param hospitalId 医院ID（可为 null，跳过校验）
     */
    private void validateHospitalScope(Long userId, Long hospitalId) {
        if (userId == null || hospitalId == null) {
            return;
        }
        // 未知医院仅保留给原有权限类型；账户机构集合必须严格受机构-医院关系约束。
        String unknownHospitalIdStr = configService.getConfigValue(SystemConfigKeyEnum.UNKNOWN_HOSPITAL_ORG_ID.getKey());
        Long unknownHospitalId = cn.hutool.core.convert.Convert.toLong(unknownHospitalIdStr, null);
        if (unknownHospitalId != null && hospitalId.equals(unknownHospitalId)
                && userHospitalService.getDataScopeType(userId) != DataScopeTypeEnum.USER_ORGS) {
            return;
        }
        if (!userHospitalService.hasPermissionOnHospital(userId, hospitalId)) {
            log.warn("用户无权操作该医院，userId={}, hospitalId={}", userId, hospitalId);
            throw new BusinessException(ErrorCodeEnum.HOSPITAL_SCOPE_DENIED);
        }
    }

    /**
     * 校验业务类型与账户类型的匹配性，以及试用订单的审批文件
     *
     * @param userId         用户ID
     * @param businessType   业务类型
     * @param approvalFileIds 审批文件ID列表
     */
    public void validateBusinessTypeRestrictions(Long userId, String businessType, List<String> approvalFileIds) {
        if (userId == null || StrUtil.isBlank(businessType)) {
            return;
        }
        com.yigongbao.module.system.user.entity.UserEntity user = userService.getById(userId);
        if (user == null) {
            return;
        }
        // 业务账户（6.2）不能选择"业务"（11.1）和"测试"（11.2）类型
        if (com.yigongbao.common.constant.StatusConstants.ACCOUNT_TYPE_BUSINESS.equals(user.getAccountType())) {
            if (com.yigongbao.common.constant.DictCodeConstants.ORDER_BUSINESS_TYPE_BUSINESS.equals(businessType)
                    || com.yigongbao.common.constant.DictCodeConstants.ORDER_BUSINESS_TYPE_TEST.equals(businessType)) {
                log.warn("业务账户不允许选择该业务类型: userId={}, accountType={}, businessType={}",
                        userId, user.getAccountType(), businessType);
                throw new BusinessException(ErrorCodeEnum.ORDER_BUSINESS_TYPE_RESTRICTED);
            }
        }
        // 业务员（自营）不能选择"测试"（11.2）类型
        if (com.yigongbao.common.enums.RoleCodeEnum.SALESMAN_SELF.getCode().equals(user.getRoleCode())) {
            if (com.yigongbao.common.constant.DictCodeConstants.ORDER_BUSINESS_TYPE_TEST.equals(businessType)) {
                log.warn("业务员（自营）不允许选择测试业务类型: userId={}, roleCode={}, businessType={}",
                        userId, user.getRoleCode(), businessType);
                throw new BusinessException(ErrorCodeEnum.ORDER_BUSINESS_TYPE_RESTRICTED);
            }
        }
        // 试用订单（11.3）必须上传审批文件
        if (com.yigongbao.common.constant.DictCodeConstants.ORDER_BUSINESS_TYPE_TRIAL.equals(businessType)) {
            if (approvalFileIds == null || approvalFileIds.isEmpty()) {
                log.warn("试用订单必须上传审批文件: userId={}, businessType={}", userId, businessType);
                throw new BusinessException(ErrorCodeEnum.ORDER_TRIAL_APPROVAL_REQUIRED);
            }
        }
    }
}
