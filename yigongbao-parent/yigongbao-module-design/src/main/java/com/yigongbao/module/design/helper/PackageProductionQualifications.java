package com.yigongbao.module.design.helper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.constant.PhysicalDeliveryConstants;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.OrderTypeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.order.mapper.OrderModificationApplyMapper;
import com.yigongbao.module.system.org.entity.OrgEntity;
import com.yigongbao.module.system.org.mapper.OrgMapper;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 首次办理生产资料时检查提单机构当前医疗器械资质。 */
@Component
@RequiredArgsConstructor
public class PackageProductionQualifications {
    private static final Integer MEDICAL = OrderTypeEnum.MEDICAL_DEVICE.getValue();
    private final OrgMapper organizations;
    private final DesignPackageMapper packages;
    private final OrderModificationApplyMapper modifications;

    public boolean isPrintCancellationHistory(OrderMainEntity order, DesignPackageEntity pkg) {
        return order != null && !PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery())
                && modifications.isProtectedPrintPackage(order.getId(), pkg.getId());
    }

    public Set<Long> protectedPackages(Collection<OrderMainEntity> orders) {
        var ids = orders.stream().filter(order -> !PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery())).map(OrderMainEntity::getId).toList();
        return ids.isEmpty() ? Set.of() : Set.copyOf(modifications.protectedPrintPackageIdsForOrders(ids));
    }

    public void requireWritable(OrderMainEntity order, DesignPackageEntity pkg) {
        if (order != null && !PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery())) {
            requireWritable(order.getId(), pkg.getId());
        }
    }

    public void requireWritable(Long orderId, Long packageId) {
        if (modifications.isProtectedPrintPackage(orderId, packageId)) {
            throw new BusinessException("该包已取消本地打印，历史生产资料仅可查看");
        }
    }

    public Set<Long> medicalOrderIds(Collection<OrderMainEntity> orders) {
        var local = orders.stream().filter(order -> MEDICAL.equals(order.getOrderType()) && order.getOrgId() != null
                && PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery())).toList();
        var orgIds = local.stream().map(OrderMainEntity::getOrgId).collect(Collectors.toSet());
        if (orgIds.isEmpty()) return Set.of();
        var qualified = medicalOrganizations(orgIds, false);
        return local.stream().filter(order -> qualified.contains(order.getOrgId())).map(OrderMainEntity::getId)
                .collect(Collectors.toSet());
    }

    public Integer associatedType(OrderMainEntity order, DesignPackageEntity pkg) {
        if (order == null || !PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery())) return null;
        return packages.selectAssociatedType(order.getId(), pkg.getId());
    }

    public Map<Long, Integer> associatedTypes(Collection<DesignPackageEntity> scope) {
        if (scope.isEmpty()) return Map.of();
        return packages.selectAssociations(scope.stream().map(DesignPackageEntity::getId).toList()).stream()
                .filter(row -> row.branch() != null)
                .collect(Collectors.toMap(DesignPackageMapper.Association::packageId, DesignPackageMapper.Association::branch));
    }

    public Map<Long, Integer> associatedTypes(Collection<DesignPackageEntity> scope, Set<Long> history) {
        if (history.isEmpty()) return associatedTypes(scope);
        var byHistory = scope.stream().collect(Collectors.partitioningBy(pkg -> history.contains(pkg.getId())));
        var result = new java.util.HashMap<>(associatedTypes(byHistory.get(false)));
        var ids = byHistory.get(true).stream().map(DesignPackageEntity::getId).toList();
        if (!ids.isEmpty()) {
            packages.selectHistoricalAssociations(ids).stream().filter(row -> row.branch() != null)
                    .forEach(row -> result.put(row.packageId(), row.branch()));
        }
        return result;
    }

    /** 首次办理时在订单锁内检查资质，已关联的分支可以继续办理。 */
    public void requireBranchAllowed(OrderMainEntity order, DesignPackageEntity pkg, int branch) {
        requireWritable(order, pkg);
        if (!PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery())) {
            if (branch == 2) throw new BusinessException("仅本地实体交付可填写加工申请单");
            return;
        }
        boolean medicalOrder = MEDICAL.equals(order.getOrderType());
        if (branch == 1 && !medicalOrder) throw new BusinessException("仅医疗器械订单可办理医疗器械生产资料");
        Integer existing = associatedType(order, pkg);
        if (existing != null) {
            if (existing != branch) throw new BusinessException(existing == 3 ? "数据包业务关联冲突" : "数据包已办理另一类生产资料");
            return;
        }
        if (medicalOrder && order.getOrgId() != null && !medicalOrganizations(List.of(order.getOrgId()), true).isEmpty()) return;
        if (branch == 1) throw new BusinessException(ErrorCodeEnum.ORG_QUALIFICATION_LIMIT.getCode(), "提单机构不具备医疗器械资质");
        var scope = packages.selectList(DesignPackageMapper.activePackages().select(DesignPackageEntity::getId).eq(DesignPackageEntity::getOrderId, order.getId()));
        if (associatedTypes(scope).values().stream().anyMatch(type -> type == 1 || type == 3)) {
            throw new BusinessException(ErrorCodeEnum.ORG_QUALIFICATION_LIMIT.getCode(), "混合办理须为医疗器械订单且提单机构具备医疗器械资质");
        }
    }

    private Set<Long> medicalOrganizations(Collection<Long> orgIds, boolean lock) {
        var query = new LambdaQueryWrapper<OrgEntity>().select(OrgEntity::getId)
                .in(OrgEntity::getId, orgIds).eq(OrgEntity::getQualificationType, MEDICAL);
        if (lock) query.last("FOR SHARE");
        return organizations.selectList(query).stream().map(OrgEntity::getId).collect(Collectors.toSet());
    }
}
