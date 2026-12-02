package com.yigongbao.module.design.controller;

import com.yigongbao.module.design.helper.PackageProductionQualifications;
import com.yigongbao.module.design.service.impl.ProcessingPackageData;
import com.yigongbao.module.design.entity.DesignPackageFileEntity;
import com.yigongbao.module.design.service.DesignPackageFileService;
import java.util.stream.Collectors;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.common.result.Result;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.design.entity.DesignPackageBatchEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignProductEntity;
import com.yigongbao.module.design.enums.DesignPackageBatchStatus;
import com.yigongbao.module.design.service.DesignPackageBatchService;
import com.yigongbao.module.design.service.DesignPackageService;
import com.yigongbao.module.design.service.DesignProductService;
import com.yigongbao.module.design.vo.DesignPackageBatchVO;
import com.yigongbao.module.order.service.OrderMainService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Tag(name = "追加设计批次")
@RestController
@RequestMapping("/design/package-batch")
@RequiredArgsConstructor
public class DesignPackageBatchController {

    private static final List<Integer> ALLOWED_STATUSES = List.of(
            2020, 2030, 3010, 3020, 3030, 3040, 4010, 5010, 5020, 5030, 5040,
            5050, 6010, 6020, 6030, 8010);

    private final OrderMainService orderMainService;
    private final DesignPackageBatchService batchService;
    private final DesignPackageService packageService;
    private final DesignProductService productService;
    private final DesignPackageFileService packageFiles;
    private final ProcessingPackageData processingPackages;
    private final com.yigongbao.module.design.helper.DesignQueryHelper designQueryHelper;
    private final PackageProductionQualifications qualifications;

    @Operation(summary = "创建追加设计批次")
    @PostMapping
    public Result<DesignPackageBatchVO> create(@RequestParam Long orderId) {
        OrderMainEntity order = checkAllowedOrder(orderId);
        designQueryHelper.checkIsAssignedDesigner(order);

        return Result.success(batchViews(List.of(batchService.createOrReuse(orderId)), order).getFirst());
    }

    @Operation(summary = "查询追加设计批次")
    @GetMapping("/{batchId}")
    public Result<DesignPackageBatchVO> get(@PathVariable Long batchId, @RequestParam Long orderId) {
        designQueryHelper.checkOrderReadable(orderId);
        DesignPackageBatchEntity entity = getOwnedBatch(orderId, batchId);
        return Result.success(batchViews(List.of(entity), orderMainService.getById(orderId)).getFirst());
    }

    @Operation(summary = "查询订单追加设计批次")
    @GetMapping
    public Result<List<DesignPackageBatchVO>> list(@RequestParam Long orderId) {
        designQueryHelper.checkOrderReadable(orderId);
        var order = orderMainService.getById(orderId);
        var batches = batchService.list(new LambdaQueryWrapper<DesignPackageBatchEntity>()
                        .eq(DesignPackageBatchEntity::getOrderId, orderId)
                        .orderByDesc(DesignPackageBatchEntity::getCreateTime));
        return Result.success(batchViews(batches, order));
    }

    private OrderMainEntity checkAllowedOrder(Long orderId) {
        orderMainService.checkNotClassicCase(orderId, "创建追加设计批次");
        OrderMainEntity order = orderMainService.getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }
        if (!ALLOWED_STATUSES.contains(order.getStatus())) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED);
        }
        return order;
    }

    private DesignPackageBatchEntity getOwnedBatch(Long orderId, Long batchId) {
        DesignPackageBatchEntity entity = batchService.getById(batchId);
        if (entity == null || !orderId.equals(entity.getOrderId())) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_PACKAGE_NOT_FOUND);
        }
        return entity;
    }

    private List<DesignPackageBatchVO> batchViews(List<DesignPackageBatchEntity> batches, OrderMainEntity order) {
        if (batches.isEmpty()) return List.of();
        var packages = packageService.list(new LambdaQueryWrapper<DesignPackageEntity>()
                .eq(DesignPackageEntity::getOrderId, batches.getFirst().getOrderId())
                .in(DesignPackageEntity::getBatchId, batches.stream().map(DesignPackageBatchEntity::getId).toList()));
        var byBatch = packages.stream().collect(Collectors.groupingBy(DesignPackageEntity::getBatchId));
        var historical = order == null ? Set.<Long>of() : qualifications.protectedPackages(List.of(order));
        var types = qualifications.associatedTypes(packages, historical);
        var routes = packages.stream().filter(pkg -> !Integer.valueOf(3).equals(types.get(pkg.getId()))).collect(Collectors.partitioningBy(pkg -> Integer.valueOf(2).equals(types.get(pkg.getId()))));
        Set<Long> completed = new HashSet<>();
        var medicalIds = routes.get(false).stream().map(DesignPackageEntity::getId).toList();
        if (!medicalIds.isEmpty()) {
            productService.list(new LambdaQueryWrapper<DesignProductEntity>()
                            .in(DesignProductEntity::getPackageId, medicalIds).select(DesignProductEntity::getPackageId))
                    .forEach(product -> completed.add(product.getPackageId()));
        }
        if (!routes.get(true).isEmpty()) {
            var ids = routes.get(true).stream().map(DesignPackageEntity::getId).toList();
            var byPackage = packageFiles.list(new LambdaQueryWrapper<DesignPackageFileEntity>()
                    .in(DesignPackageFileEntity::getPackageId, ids)).stream()
                    .collect(Collectors.groupingBy(DesignPackageFileEntity::getPackageId));
            processingPackages.summaries(order, routes.get(true), byPackage, false, historical).forEach((id, summary) -> {
                if (summary.complete()) completed.add(id);
            });
        }
        return batches.stream().map(batch -> toVO(batch, byBatch.getOrDefault(batch.getId(), List.of()), completed)).toList();
    }

    private DesignPackageBatchVO toVO(DesignPackageBatchEntity entity, List<DesignPackageEntity> packages, Set<Long> completed) {
        DesignPackageBatchVO vo = new DesignPackageBatchVO();
        vo.setBatchId(entity.getId());
        vo.setBatchNo(entity.getBatchNo());
        vo.setOrderId(entity.getOrderId());
        vo.setStatus(entity.getStatus());
        vo.setSourceOrderStatus(entity.getSourceOrderStatus());
        vo.setPackageCount(packages.size());
        vo.setCompletedPackageCount((int) packages.stream().filter(pkg -> completed.contains(pkg.getId())).count());
        vo.setCanEdit(!DesignPackageBatchStatus.COMPLETED.name().equals(entity.getStatus())
                && !DesignPackageBatchStatus.CANCELLED.name().equals(entity.getStatus()));
        vo.setCreateTime(entity.getCreateTime());
        vo.setCompletedTime(entity.getCompletedTime());
        return vo;
    }
}
