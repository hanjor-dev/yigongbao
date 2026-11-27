package com.yigongbao.module.design.helper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.constant.PhysicalDeliveryConstants;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.OrderTypeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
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

    /** 首次办理时在订单锁内检查资质，已关联的分支可以继续办理。 */
    public void requireBranchAllowed(OrderMainEntity order, DesignPackageEntity pkg, int branch) {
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
