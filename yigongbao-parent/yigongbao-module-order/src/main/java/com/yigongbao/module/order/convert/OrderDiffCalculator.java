package com.yigongbao.module.order.convert;

import com.yigongbao.common.enums.OrderTypeEnum;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import com.yigongbao.common.constant.PhysicalDeliveryConstants;
import com.yigongbao.module.order.validator.OrderDataValidator;

import cn.hutool.core.collection.CollUtil;
import com.yigongbao.common.entity.BaseEntity;
import com.yigongbao.common.constant.StatusConstants;
import com.yigongbao.module.basic.hospitalDept.entity.HospitalDeptEntity;
import com.yigongbao.module.basic.hospitalDept.service.HospitalDeptService;
import com.yigongbao.module.basic.hospitalDept.vo.HospitalDeptVO;
import com.yigongbao.module.basic.rebuildProject.service.RebuildProjectService;
import com.yigongbao.module.basic.rebuildProject.vo.RebuildProjectDetailVO;
import com.yigongbao.module.system.doctor.entity.DoctorEntity;
import com.yigongbao.module.system.doctor.service.DoctorService;
import com.yigongbao.module.system.doctor.vo.DoctorVO;
import com.yigongbao.module.system.org.entity.OrgEntity;
import com.yigongbao.module.system.org.service.OrgService;
import com.yigongbao.module.system.dict.service.DictService;
import com.yigongbao.module.system.dict.vo.DictVO;
import com.yigongbao.module.order.dto.diff.*;
import com.yigongbao.module.order.dto.draft.OrderItemDraftItemDTO;
import com.yigongbao.module.order.dto.modify.OrderModifyFullDTO;
import com.yigongbao.module.order.entity.OrderDraftEntity;
import com.yigongbao.module.order.entity.OrderFileEntity;
import com.yigongbao.module.order.entity.OrderItemEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 订单修改差异计算器
 * 计算当前订单数据与修改请求之间的差异
 *
 * @author hanjor
 * @date 2026-06-08
 */
@Component
@RequiredArgsConstructor
public class OrderDiffCalculator {

    private static final String FILE_CATEGORY_IMAGE_DATA = "10.1";
    private static final String FILE_CATEGORY_IMAGE_REPORT = "10.2";
    private static final String FILE_CATEGORY_APPROVAL = "10.20";

    private final OrgService orgService;
    private final HospitalDeptService hospitalDeptService;
    private final DoctorService doctorService;
    private final DictService dictService;
    private final RebuildProjectService rebuildProjectService;

    /**
     * 计算订单修改差异
     *
     * @param currentOrder 当前订单数据
     * @param currentItems 当前订单项列表
     * @param currentFiles 当前订单文件列表
     * @param modifyDto 修改请求数据
     * @return 差异对象
     */
    public OrderModificationDiff calculateDiff(
            OrderDraftEntity currentOrder,
            List<OrderItemEntity> currentItems,
            List<OrderFileEntity> currentFiles,
            OrderModifyFullDTO modifyDto) {

        OrderModificationDiff diff = new OrderModificationDiff();

        // 1. 基础信息差异
        // 仅用合并后的标量生成预览，审批指令保留原始缺省字段。
        OrderModifyFullDTO preview = BeanUtil.copyProperties(currentOrder, OrderModifyFullDTO.class);
        BeanUtil.copyProperties(modifyDto, preview, CopyOptions.create().ignoreNullValue());
        diff.setInfoFields(calculateBasicInfoDiff(currentOrder, preview));

        // 2. 订单项差异
        diff.setItems(modifyDto.getItems() == null
                ? null : calculateItemsDiff(currentItems, modifyDto.getItems()));

        // 3. 文件差异
        calculateAndSetFilesDiff(diff, currentFiles, modifyDto);

        return diff;
    }

    /**
     * 计算基础信息字段差异
     */
    private List<FieldDiff> calculateBasicInfoDiff(OrderDraftEntity current, OrderModifyFullDTO dto) {
        List<FieldDiff> diffs = new ArrayList<>();

        // 患者姓名
        addDiffIfChanged(diffs, "patientName", "患者姓名",
                current.getPatientName(), dto.getPatientName());

        // 患者年龄
        addDiffIfChanged(diffs, "patientAge", "患者年龄",
                current.getPatientAge(), dto.getPatientAge());

        // 患者性别
        if (!Objects.equals(current.getPatientGender(), dto.getPatientGender())) {
            String oldDisplay = getGenderDisplay(current.getPatientGender());
            String newDisplay = getGenderDisplay(dto.getPatientGender());
            diffs.add(new FieldDiff("patientGender", "患者性别",
                    current.getPatientGender(), dto.getPatientGender(),
                    oldDisplay, newDisplay));
        }

        // 医院
        if (!Objects.equals(current.getHospitalId(), dto.getHospitalId())) {
            String oldDisplay = current.getHospitalName();
            OrgEntity org = orgService.getById(dto.getHospitalId());
            String newDisplay = org != null ? org.getOrgName() : "未知医院";
            diffs.add(new FieldDiff("hospitalId", "医院",
                    String.valueOf(current.getHospitalId()),
                    String.valueOf(dto.getHospitalId()),
                    oldDisplay, newDisplay));
        }

        // 医院科室
        if (!Objects.equals(current.getHospitalDeptId(), dto.getHospitalDeptId())) {
            String oldDisplay = current.getHospitalDeptName();
            HospitalDeptVO dept = hospitalDeptService.getById(dto.getHospitalDeptId());
            String newDisplay = dept != null ? dept.getHospitalDeptName() : "未知科室";
            diffs.add(new FieldDiff("hospitalDeptId", "医院科室",
                    String.valueOf(current.getHospitalDeptId()),
                    String.valueOf(dto.getHospitalDeptId()),
                    oldDisplay, newDisplay));
        }

        // 医生
        if (!Objects.equals(current.getDoctorId(), dto.getDoctorId())) {
            String oldDisplay = current.getDoctorName();
            DoctorVO doctor = doctorService.getById(dto.getDoctorId());
            String newDisplay = doctor != null ? doctor.getDoctorName() : "未知医生";
            diffs.add(new FieldDiff("doctorId", "医生",
                    String.valueOf(current.getDoctorId()),
                    String.valueOf(dto.getDoctorId()),
                    oldDisplay, newDisplay));
        }

        // 是否加急
        addDiffIfChanged(diffs, "isUrgent", "是否加急",
                current.getIsUrgent(), dto.getIsUrgent(),
                Integer.valueOf(StatusConstants.YES).equals(current.getIsUrgent()) ? "是" : "否",
                Integer.valueOf(StatusConstants.YES).equals(dto.getIsUrgent()) ? "是" : "否");

        // 是否邮寄
        addDiffIfChanged(diffs, "isPostal", "是否邮寄",
                current.getIsPostal(), dto.getIsPostal(),
                Integer.valueOf(StatusConstants.YES).equals(current.getIsPostal()) ? "是" : "否",
                Integer.valueOf(StatusConstants.YES).equals(dto.getIsPostal()) ? "是" : "否");

        // 邮寄地址
        addDiffIfChanged(diffs, "postalAddress", "邮寄地址",
                current.getPostalAddress(), dto.getPostalAddress());

        // 期望交付时间
        addDiffIfChanged(diffs, "expectedDeliveryDate", "期望交付时间",
                current.getExpectedDeliveryDate(), dto.getExpectedDeliveryDate());

        // 是否需要实物交付
        if (!Objects.equals(current.getNeedsPhysicalDelivery(), dto.getNeedsPhysicalDelivery())) {
            String oldDisplay = getPhysicalDeliveryShortName(current.getNeedsPhysicalDelivery());
            String newDisplay = getPhysicalDeliveryShortName(dto.getNeedsPhysicalDelivery());
            diffs.add(new FieldDiff("needsPhysicalDelivery", "是否需要实物交付",
                    String.valueOf(current.getNeedsPhysicalDelivery()),
                    String.valueOf(dto.getNeedsPhysicalDelivery()),
                    oldDisplay, newDisplay));
        }

        // 订单类型（医疗器械/非医疗器械）
        if (!Objects.equals(current.getOrderType(), dto.getOrderType())) {
            String oldDisplay = OrderTypeEnum.displayNameOf(current.getOrderType());
            String newDisplay = OrderTypeEnum.displayNameOf(dto.getOrderType());
            diffs.add(new FieldDiff("orderType", "订单类型",
                    Objects.toString(current.getOrderType(), null),
                    Objects.toString(dto.getOrderType(), null),
                    oldDisplay, newDisplay));
        }

        int oldProvideUdi = Integer.valueOf(1).equals(current.getProvideUdi()) ? 1 : 0;
        int newProvideUdi = OrderDataValidator.resolveProvideUdi(
                dto.getOrderType(), dto.getProvideUdi(), current.getProvideUdi());
        addDiffIfChanged(diffs, "provideUdi", "提供UDI码", oldProvideUdi, newProvideUdi,
                oldProvideUdi == 1 ? "是" : "否", newProvideUdi == 1 ? "是" : "否");

        // 业务类型
        if (!Objects.equals(current.getBusinessType(), dto.getBusinessType())) {
            String oldDisplay = getBusinessTypeDisplay(current.getBusinessType());
            String newDisplay = getBusinessTypeDisplay(dto.getBusinessType());
            diffs.add(new FieldDiff("businessType", "业务类型",
                    current.getBusinessType(),
                    dto.getBusinessType(),
                    oldDisplay, newDisplay));
        }

        return diffs;
    }

    private String getPhysicalDeliveryShortName(Integer value) {
        if (value == null) {
            return null;
        }
        return switch (value) {
            case PhysicalDeliveryConstants.NO_PHYSICAL_DELIVERY -> "否";
            case PhysicalDeliveryConstants.NEEDS_PHYSICAL_DELIVERY -> "是";
            case PhysicalDeliveryConstants.REMOTE_PRINTING -> "异地打印";
            default -> "未知";
        };
    }

    /**
     * 计算订单项差异
     */
    private ItemsDiff calculateItemsDiff(List<OrderItemEntity> currentItems, List<OrderItemDraftItemDTO> newItems) {
        ItemsDiff diff = new ItemsDiff();

        // 构建当前订单项的映射（通过id匹配）
        Map<Long, OrderItemEntity> currentMap = currentItems.stream()
                .collect(Collectors.toMap(OrderItemEntity::getId, item -> item));

        // 构建新订单项的映射（通过id匹配）
        Map<Long, OrderItemDraftItemDTO> newMap = newItems.stream()
                .filter(item -> item.getId() != null)
                .collect(Collectors.toMap(OrderItemDraftItemDTO::getId, item -> item));

        List<ItemsDiff.OrderItemSummary> added = new ArrayList<>();
        List<ItemsDiff.OrderItemSummary> deleted = new ArrayList<>();
        List<ItemsDiff.OrderItemSummary> modified = new ArrayList<>();

        // 查找删除和修改的订单项
        for (OrderItemEntity currentItem : currentItems) {
            Long itemId = currentItem.getId();
            if (!newMap.containsKey(itemId)) {
                // 当前项在新数据中不存在，标记为删除
                deleted.add(createItemSummary(currentItem));
            } else {
                // 当前项在新数据中存在，检查是否有修改
                OrderItemDraftItemDTO newItem = newMap.get(itemId);
                if (isItemModified(currentItem, newItem)) {
                    boolean newSelection = newItem.hasCategoryChange(currentItem.getCategoryCode())
                            || !Objects.equals(currentItem.getProjectId(), newItem.getProjectId());
                    modified.add(newSelection ? createItemSummaryFromDTO(newItem) : createItemSummary(currentItem));
                }
            }
        }

        // 查找新增的订单项（id为null或不在当前映射中）
        for (OrderItemDraftItemDTO newItem : newItems) {
            if (newItem.getId() == null || !currentMap.containsKey(newItem.getId())) {
                added.add(createItemSummaryFromDTO(newItem));
            }
        }

        diff.setAdded(added);
        diff.setDeleted(deleted);
        diff.setModified(modified);

        return diff;
    }

    /**
     * 判断订单项是否被修改
     */
    private boolean isItemModified(OrderItemEntity current, OrderItemDraftItemDTO newItem) {
        return !Objects.equals(current.getBodyPartId(), newItem.getBodyPartId())
                || newItem.hasCategoryChange(current.getCategoryCode())
                || !Objects.equals(current.getProjectId(), newItem.getProjectId())
                || !Objects.equals(current.getProjectDesc(), newItem.getProjectDesc())
                || !Objects.equals(current.getFormingRequirement(), newItem.getFormingRequirement())
                || !Objects.equals(current.getOtherRequirement(), newItem.getOtherRequirement());
    }

    /**
     * 从OrderItemEntity创建摘要
     */
    private ItemsDiff.OrderItemSummary createItemSummary(OrderItemEntity item) {
        ItemsDiff.OrderItemSummary summary = new ItemsDiff.OrderItemSummary();
        summary.setProjectName(item.getProjectName());
        summary.setBodyPartName(item.getBodyPartName());
        summary.setCategoryName(item.getCategoryName());
        return summary;
    }

    /**
     * 从OrderItemDraftItemDTO创建摘要
     */
    private ItemsDiff.OrderItemSummary createItemSummaryFromDTO(OrderItemDraftItemDTO item) {
        ItemsDiff.OrderItemSummary summary = new ItemsDiff.OrderItemSummary();
        summary.setProjectName(item.getProjectName());
        summary.setBodyPartName(item.getBodyPartName());
        if (item.getProjectId() != null && rebuildProjectService != null) {
            RebuildProjectDetailVO project = rebuildProjectService.getDetailById(item.getProjectId());
            if (project != null) {
                summary.setCategoryName(project.getCategoryName());
            }
        }
        return summary;
    }

    /**
     * 计算文件差异
     */
    private void calculateAndSetFilesDiff(OrderModificationDiff diff, List<OrderFileEntity> currentFiles, OrderModifyFullDTO dto) {
        // 影像资料差异
        if (dto.getImageDataFileIds() != null) {
            diff.setImageData(calculateImageDiff(currentFiles, dto.getImageDataFileIds(), FILE_CATEGORY_IMAGE_DATA));
        }
        // 影像报告差异
        if (dto.getImageReportFileIds() != null) {
            diff.setImageReport(calculateImageDiff(currentFiles, dto.getImageReportFileIds(), FILE_CATEGORY_IMAGE_REPORT));
        }
        // 免费业务审批文件差异
        if (dto.getApprovalFileIds() != null) {
            diff.setApprovalFile(calculateImageDiff(currentFiles, dto.getApprovalFileIds(), FILE_CATEGORY_APPROVAL));
        }
    }

    private ImageDiff calculateImageDiff(
            List<OrderFileEntity> currentFiles, List<String> newFileIds, String fileCategory) {
        // 获取当前该类别的文件ID列表
        Set<String> currentIds = currentFiles.stream()
                .filter(f -> fileCategory.equals(f.getFileCategory()))
                .map(OrderFileEntity::getFileId)
                .collect(Collectors.toSet());
        Set<String> newIds = new HashSet<>(CollUtil.emptyIfNull(newFileIds));

        // 计算新增和删除
        List<String> added = newIds.stream().filter(id -> !currentIds.contains(id)).toList();
        List<String> deleted = currentIds.stream().filter(id -> !newIds.contains(id)).toList();

        ImageDiff imageDiff = new ImageDiff();
        imageDiff.setAdded(added.isEmpty() ? null : added);
        imageDiff.setDeleted(deleted.isEmpty() ? null : deleted);
        return imageDiff;
    }

    /**
     * 辅助方法：如果值变化则添加差异记录（不带display）
     */
    private void addDiffIfChanged(List<FieldDiff> diffs, String fieldName, String fieldLabel,
                                   Object oldValue, Object newValue) {
        if (!Objects.equals(oldValue, newValue)) {
            diffs.add(new FieldDiff(fieldName, fieldLabel,
                    String.valueOf(oldValue), String.valueOf(newValue)));
        }
    }

    /**
     * 辅助方法：如果值变化则添加差异记录（带display）
     */
    private void addDiffIfChanged(List<FieldDiff> diffs, String fieldName, String fieldLabel,
                                   Object oldValue, Object newValue,
                                   String oldDisplay, String newDisplay) {
        if (!Objects.equals(oldValue, newValue)) {
            diffs.add(new FieldDiff(fieldName, fieldLabel,
                    String.valueOf(oldValue), String.valueOf(newValue),
                    oldDisplay, newDisplay));
        }
    }

    /**
     * 获取性别的中文显示名称
     */
    private String getGenderDisplay(String genderCode) {
        if (genderCode == null) {
            return null;
        }
        DictVO dict = dictService.getByDictCode(genderCode);
        return dict != null ? dict.getDictName() : genderCode;
    }

    /**
     * 获取业务类型显示名称
     */
    private String getBusinessTypeDisplay(String businessType) {
        if (businessType == null) {
            return null;
        }
        DictVO dict = dictService.getByDictCode(businessType);
        return dict != null ? dict.getDictName() : businessType;
    }
}
