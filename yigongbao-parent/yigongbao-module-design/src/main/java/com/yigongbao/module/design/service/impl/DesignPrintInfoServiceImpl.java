package com.yigongbao.module.design.service.impl;

import com.yigongbao.module.design.helper.PackageProductionQualifications;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import cn.hutool.core.collection.CollUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yigongbao.common.constant.StatusConstants;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.product.entity.ProductSpecEntity;
import com.yigongbao.module.basic.product.service.ProductService;
import com.yigongbao.module.basic.product.service.ProductSpecService;
import com.yigongbao.module.basic.product.vo.ProductVO;
import com.yigongbao.module.design.dto.SavePrintInfoDTO;
import com.yigongbao.module.design.dto.SavePrintInfoItemDTO;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignPackageBatchEntity;
import com.yigongbao.module.design.entity.DesignPackageFileEntity;
import com.yigongbao.module.design.entity.DesignProductEntity;
import com.yigongbao.module.design.entity.DesignProductFileEntity;
import com.yigongbao.module.design.mapper.DesignDrawingMapper;
import com.yigongbao.module.design.mapper.DesignInstructionMapper;
import com.yigongbao.module.design.service.DesignPackageFileService;
import com.yigongbao.module.design.service.DesignPackageService;
import com.yigongbao.module.design.service.DesignPrintInfoService;
import com.yigongbao.module.design.service.DesignProductFileService;
import com.yigongbao.module.design.service.DesignProductService;
import com.yigongbao.module.design.vo.DesignProductVO;
import com.yigongbao.module.design.vo.PrintInfoListVO;
import com.yigongbao.module.design.vo.PrintInfoOptionsVO;
import com.yigongbao.module.order.service.OrderMainService;
import com.yigongbao.module.system.dict.service.DictService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 打印信息管理 Service 实现类
 *
 * @author hanjor
 * @date 2026-04-15
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DesignPrintInfoServiceImpl implements DesignPrintInfoService {

    private final OrderMainMapper orderMainMapper;
    private final OrderMainService orderMainService;
    private final ProductService productService;
    private final ProductSpecService productSpecService;
    private final DesignPackageService packageService;
    private final DesignPackageFileService packageFileService;
    private final DesignProductService designProductService;
    private final DesignProductFileService productFileService;
    private final DictService dictService;
    private final DesignInstructionMapper instructionMapper;
    private final DesignDrawingMapper drawingMapper;
    private final com.yigongbao.module.design.helper.DesignQueryHelper designQueryHelper;
    private final com.yigongbao.module.design.service.DesignPackageBatchService packageBatchService;
    private final PackageProductionQualifications qualifications;

    /**
     * 获取打印信息选项数据以及包级已保存回显字段
     *
     * @param orderId   订单ID
     * @param packageId 数据包ID
     * @return 选项 VO（designMode、产品树、材质、颜色分组、包级字段回显）
     */
    @Override
    public PrintInfoOptionsVO getOptions(Long orderId, Long packageId) {
        return getOptions(orderId, packageId, null);
    }

    @Override
    public PrintInfoOptionsVO getOptions(Long orderId, Long packageId, Long batchId) {
        var context = checkPrintInfoAccess(orderId, packageId, batchId, false);

        PrintInfoOptionsVO vo = new PrintInfoOptionsVO();
        vo.setDesignMode(null);

        PrintProductCatalog.populate(vo, productService, dictService);

        // 5. 回填包级已保存字段（productMark、packQuantity、remark）
        var pkg = context.pkg();
        vo.setProductMark(pkg.getProductMark());
        vo.setPackQuantity(pkg.getPackQuantity());
        vo.setRemark(pkg.getRemark());
        vo.setPackageId(pkg.getId());
        vo.setBatchId(pkg.getBatchId());
        vo.setBatchStatus(context.batchStatus());
        vo.setEditable(context.editable());
        vo.setCanSave(context.editable());
        vo.setCanDelete(context.editable());
        if (context.editable()) {
            var filled = productFileService.getFilledPackageFileIds(List.of(packageId));
            vo.setAllowedPackageFileIds(packageFileService.list(new LambdaQueryWrapper<DesignPackageFileEntity>()
                            .eq(DesignPackageFileEntity::getPackageId, packageId).select(DesignPackageFileEntity::getId))
                    .stream().map(DesignPackageFileEntity::getId).filter(id -> !filled.contains(id)).toList());
        } else {
            vo.setAllowedPackageFileIds(List.of());
        }
        return vo;
    }

    /**
     * 查询数据包打印信息列表（按 sort_order 升序）
     *
     * @param orderId   订单ID
     * @param packageId 数据包ID
     * @return 打印信息列表（包含数据包级别字段和产品列表）
     */
    @Override
    public PrintInfoListVO listPrintInfo(Long orderId, Long packageId) {
        return listPrintInfoInternal(orderId, packageId, null);
    }

    @Override
    public PrintInfoListVO listPrintInfo(Long orderId, Long packageId, Long batchId) {
        return listPrintInfoInternal(orderId, packageId, batchId);
    }

    private PrintInfoListVO listPrintInfoInternal(Long orderId, Long packageId, Long batchId) {
        // 1. 校验 packageId 属于 orderId，并回填包级字段（checkDesignPhase 含数据权限校验）
        var context = checkPrintInfoAccess(orderId, packageId, batchId, false);
        var pkg = context.pkg();

        PrintInfoListVO result = new PrintInfoListVO();
        result.setProductMark(pkg.getProductMark());
        result.setPackQuantity(pkg.getPackQuantity());
        result.setRemark(pkg.getRemark());
        result.setPackageId(pkg.getId());
        result.setBatchId(pkg.getBatchId());
        result.setBatchStatus(context.batchStatus());
        result.setEditable(context.editable());
        result.setCanSave(context.editable());
        result.setCanDelete(context.editable());

        // 2. 查询产品列表
        List<DesignProductEntity> entities = designProductService.list(
                new LambdaQueryWrapper<DesignProductEntity>()
                        .eq(DesignProductEntity::getPackageId, packageId)
                        .orderByAsc(DesignProductEntity::getSortOrder));

        result.setPrintInfoCompleted(!entities.isEmpty());
        if (entities.isEmpty()) {
            result.setItems(Collections.emptyList());
            return result;
        }

        // 3. 批量加载 product 的 category/categoryName（按方案B：查询时关联获取）
        List<Long> productIds = entities.stream().map(DesignProductEntity::getProductId).distinct().toList();
        Map<Long, ProductVO> productMap = new java.util.HashMap<>();
        for (Long pid : productIds) {
            ProductVO product = productService.getById(pid);
            if (product != null) {
                productMap.put(pid, product);
            }
        }

        // 4. 批量查关联文件，按 designProductId 分组
        List<Long> designProductIds = entities.stream().map(DesignProductEntity::getId).toList();
        List<DesignProductFileEntity> allFiles = productFileService.listByProductIds(designProductIds);
        Map<Long, List<DesignProductFileEntity>> fileMap = allFiles.stream()
                .collect(Collectors.groupingBy(DesignProductFileEntity::getDesignProductId));

        // 5. 组装 VO
        List<DesignProductVO> items = entities.stream().map(e -> {
            DesignProductVO vo = toVO(e);
            // 补充 product 的 category/categoryName
            ProductVO product = productMap.get(e.getProductId());
            if (product != null) {
                vo.setCategory(product.getCategory());
                vo.setCategoryName(product.getCategoryName());
            }
            List<DesignProductFileEntity> files = fileMap.getOrDefault(e.getId(), List.of());
            vo.setFiles(files.stream().map(f -> {
                DesignProductVO.ProductFileVO fvo = new DesignProductVO.ProductFileVO();
                fvo.setId(f.getId());
                fvo.setPackageFileId(f.getPackageFileId());
                fvo.setPackageFileName(com.yigongbao.module.design.helper.DesignDisplayFiles.fileName(context.order(), f.getPackageFileName()));
                return fvo;
            }).toList());
            return vo;
        }).toList();

        result.setItems(items);
        return result;
    }

    /**
     * 保存打印信息（整包替换）
     * 空列表表示清空，合法操作
     *
     * @param orderId   订单ID
     * @param packageId 数据包ID
     * @param dto       请求 DTO
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void savePrintInfo(Long orderId, Long packageId, SavePrintInfoDTO dto) {
        savePrintInfo(orderId, packageId, null, dto);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void savePrintInfo(Long orderId, Long packageId, Long batchId, SavePrintInfoDTO dto) {
        // 1. 校验订单状态和操作人
        var context = checkPrintInfoAccess(orderId, packageId, batchId, true);

        // 2. 校验 packageId 属于 orderId

        List<SavePrintInfoItemDTO> items = dto.getItems();
        if (items != null) {
            for (int index = 0; index < items.size(); index++) {
                List<Long> fileIds = items.get(index).getPackageFileIds();
                if (fileIds != null && fileIds.stream().distinct().count() != fileIds.size()) {
                    throw new BusinessException("第 " + (index + 1) + " 行打印产品重复选择了模型文件");
                }
            }
        }

        // 3. 删除旧产品行的关联文件（先删文件关联，再删产品行）
        List<Long> oldProductIds = designProductService.list(
                new LambdaQueryWrapper<DesignProductEntity>()
                        .eq(DesignProductEntity::getPackageId, packageId)
                        .select(DesignProductEntity::getId))
                .stream().map(DesignProductEntity::getId).toList();
        boolean clearPhysical = context.physical() && CollUtil.isEmpty(items);
        if (clearPhysical && oldProductIds.isEmpty()) throw new BusinessException("请先添加医疗打印产品明细");
        if (!oldProductIds.isEmpty()) {
            productFileService.removeByProductIds(oldProductIds);
        }

        // 4. 删除旧产品行
        designProductService.remove(
                new LambdaQueryWrapper<DesignProductEntity>()
                        .eq(DesignProductEntity::getPackageId, packageId));

        if (CollUtil.isNotEmpty(items)) {
            // 5. 校验所有 packageFileIds 均属于该 packageId（allFileIds 为空时跳过）
            Set<Long> allFileIds = items.stream()
                    .flatMap(item -> item.getPackageFileIds().stream())
                    .collect(Collectors.toSet());
            if (!allFileIds.isEmpty()) {
                long validFileCount = packageFileService.count(
                        new LambdaQueryWrapper<DesignPackageFileEntity>()
                                .eq(DesignPackageFileEntity::getPackageId, packageId)
                                .in(DesignPackageFileEntity::getId, allFileIds));
                if (validFileCount != allFileIds.size()) {
                    throw new BusinessException(ErrorCodeEnum.ORDER_FILE_NOT_FOUND, "部分文件不属于该数据包");
                }
            }

            // 6. 校验 productId / specId，批量加载产品和 spec 对象（用于覆盖 productName/certNo）
            Set<Long> productIds = items.stream().map(SavePrintInfoItemDTO::getProductId).collect(Collectors.toSet());
            Set<Long> specIds = items.stream().map(SavePrintInfoItemDTO::getSpecId).collect(Collectors.toSet());
            List<ProductSpecEntity> specList = productSpecService.listByIds(specIds);
            Map<Long, ProductSpecEntity> specMap = specList.stream()
                    .collect(Collectors.toMap(ProductSpecEntity::getId, s -> s));

            // 批量加载产品信息，避免下方插入循环中 N+1 查询
            Map<Long, ProductVO> productMap = new java.util.HashMap<>();
            for (Long productId : productIds) {
                ProductVO product = productService.getById(productId);
                if (product == null || product.getStatus() == null || product.getStatus() != StatusConstants.NORMAL) {
                    throw new BusinessException(ErrorCodeEnum.PRODUCT_NOT_FOUND);
                }
                productMap.put(productId, product);
            }

            for (SavePrintInfoItemDTO item : items) {
                // 校验 specId 存在、status=1，且 spec.productId == productId
                ProductSpecEntity spec = specMap.get(item.getSpecId());
                if (spec == null || spec.getStatus() == null || spec.getStatus() != StatusConstants.NORMAL) {
                    throw new BusinessException(ErrorCodeEnum.PRODUCT_SPEC_NOT_FOUND);
                }
                if (!spec.getProductId().equals(item.getProductId())) {
                    throw new BusinessException(ErrorCodeEnum.PARAM_ERROR);
                }
            }

            // 7. 批量插入新产品行（sortOrder 由服务端按提交顺序赋值，忽略前端传值）
            List<DesignProductEntity> entities = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                SavePrintInfoItemDTO item = items.get(i);
                DesignProductEntity entity = new DesignProductEntity();
                BeanUtils.copyProperties(item, entity);
                entity.setOrderId(orderId);
                entity.setPackageId(packageId);
                // productName/certNo 均从主数据取，覆盖前端传值，保证 Excel 填充时不为空
                ProductVO product = productMap.get(item.getProductId());
                entity.setProductName(product != null ? product.getProductName() : null);
                entity.setProductCategory(product != null ? product.getCategory() : null);
                entity.setProductCategoryName(product != null ? product.getCategoryName() : null);
                ProductSpecEntity spec = specMap.get(item.getSpecId());
                entity.setCertNo(spec.getCertNo());
                entity.setSpecName(spec.getSpecName());
                // sortOrder 由服务端按提交顺序赋值（0-based），不信任前端传值
                entity.setSortOrder(i);
                entities.add(entity);
            }
            designProductService.saveBatch(entities);

            // 8. 批量插入关联文件行（遍历每个产品行及其 packageFileIds）
            // 预加载所有涉及的 packageFile 文件名，避免在循环中逐条查询
            Map<Long, String> fileNameMap = packageFileService.listByIds(allFileIds).stream()
                    .collect(Collectors.toMap(DesignPackageFileEntity::getId, DesignPackageFileEntity::getFileName));
            List<DesignProductFileEntity> fileEntities = new ArrayList<>();
            for (int i = 0; i < entities.size(); i++) {
                DesignProductEntity saved = entities.get(i);
                List<Long> fileIds = items.get(i).getPackageFileIds();
                for (int j = 0; j < fileIds.size(); j++) {
                    Long fileId = fileIds.get(j);
                    DesignProductFileEntity dpf = new DesignProductFileEntity();
                    dpf.setDesignProductId(saved.getId());
                    dpf.setPackageFileId(fileId);
                    dpf.setPackageFileName(fileNameMap.get(fileId));
                    dpf.setSortOrder(j);
                    fileEntities.add(dpf);
                }
            }
            productFileService.saveBatch(fileEntities);
        }

        // 9. 更新 design_package 包级字段（productMark、packQuantity、remark）
        if (clearPhysical) {
            clearPrintHeader(packageId);
        } else {
            DesignPackageEntity pkgUpdate = new DesignPackageEntity();
            pkgUpdate.setId(packageId);
            pkgUpdate.setProductMark(dto.getProductMark());
            pkgUpdate.setPackQuantity(dto.getPackQuantity());
            pkgUpdate.setRemark(dto.getRemark());
            packageService.updateById(pkgUpdate);
        }

        // 10. 打印信息变化，重置该数据包的指令单和图纸确认状态（is_confirmed=0）
        resetConfirmedStatus(packageId);

        log.info("保存打印信息: orderId={}, packageId={}, itemCount={}", orderId, packageId, dto.getItems().size());
    }

    /**
     * 删除单条打印信息
     *
     * @param orderId     订单ID
     * @param packageId   数据包ID
     * @param printInfoId 打印信息ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deletePrintInfo(Long orderId, Long packageId, Long printInfoId) {
        deletePrintInfo(orderId, packageId, null, printInfoId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deletePrintInfo(Long orderId, Long packageId, Long batchId, Long printInfoId) {
        // 1. 校验订单状态和操作人
        var context = checkPrintInfoAccess(orderId, packageId, batchId, true);

        // 2. 查询并验证 orderId 和 packageId 匹配
        DesignProductEntity entity = designProductService.getById(printInfoId);
        if (entity == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND);
        }
        if (!entity.getOrderId().equals(orderId) || !entity.getPackageId().equals(packageId)) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND);
        }

        // 3. 先删关联文件行，再删产品行
        productFileService.removeByProductId(printInfoId);
        designProductService.removeById(printInfoId);
        if (context.physical() && designProductService.countByPackageId(packageId) == 0) clearPrintHeader(packageId);

        // 4. 打印信息变化，重置该数据包的指令单和图纸确认状态（is_confirmed=0）
        resetConfirmedStatus(packageId);

        log.info("删除打印信息: printInfoId={}, packageId={}", printInfoId, packageId);
    }

    // ==================== 私有方法 ====================

    /**
     * 重置数据包下所有指令单和图纸的确认状态（打印信息变化时调用）
     *
     * @param packageId 数据包ID
     */
    private void resetConfirmedStatus(Long packageId) {
        DesignDocumentFreshness.invalidate(packageId, instructionMapper, drawingMapper);
    }

    /**
     * 校验订单存在且处于可操作的设计阶段（委托 DesignQueryHelper）
     */
    private OrderMainEntity checkDesignPhase(Long orderId) {
        OrderMainEntity order = designQueryHelper.checkDesignPhase(orderId);
        if (order == null || !Set.of(1030, 2010, 2020).contains(order.getStatus())) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED);
        }
        return order;
    }

    private void clearPrintHeader(Long packageId) {
        packageService.update(new LambdaUpdateWrapper<DesignPackageEntity>().eq(DesignPackageEntity::getId, packageId)
                .set(DesignPackageEntity::getProductMark, null).set(DesignPackageEntity::getPackQuantity, null)
                .set(DesignPackageEntity::getRemark, null));
    }

    private record PrintInfoContext(OrderMainEntity order, DesignPackageEntity pkg, String batchStatus, boolean editable, boolean physical) {}

    private PrintInfoContext checkPrintInfoAccess(Long orderId, Long packageId, Long batchId, boolean mutation) {
        if (mutation) orderMainMapper.selectByIdForUpdate(orderId);
        OrderMainEntity order = batchId == null && mutation ? checkDesignPhase(orderId) : orderMainService.getById(orderId);
        if (order == null) throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        designQueryHelper.checkOrderReadable(orderId);
        if (mutation) checkIsAssignedDesigner(order);
        var pkg = packageService.getById(packageId);
        if (pkg == null || !orderId.equals(pkg.getOrderId())
                || ((batchId != null || mutation) && !java.util.Objects.equals(batchId, pkg.getBatchId()))) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_PACKAGE_NOT_FOUND);
        }
        if (mutation) qualifications.requireBranchAllowed(order, pkg, 1);
        Integer branch = qualifications.associatedType(order, pkg);
        boolean processing = branch != null && branch != 1;

        String batchStatus = null;
        boolean editable;
        if (batchId == null) {
            var activeBatch = packageBatchService.findUnfinished(orderId);
            editable = pkg.getBatchId() == null && Set.of(1030, 2010, 2020).contains(order.getStatus())
                    && (activeBatch == null || Integer.valueOf(2020).equals(activeBatch.getSourceOrderStatus()));
        } else {
            var query = new LambdaQueryWrapper<DesignPackageBatchEntity>().eq(DesignPackageBatchEntity::getId, batchId)
                    .eq(DesignPackageBatchEntity::getOrderId, orderId);
            if (mutation) query.last("FOR UPDATE");
            var batch = packageBatchService.getOne(query, false);
            if (batch == null || "CANCELLED".equals(batch.getStatus())) {
                throw new BusinessException(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED);
            }
            batchStatus = batch.getStatus();
            editable = !"COMPLETED".equals(batchStatus)
                    && Set.of(2020, 2030, 3010, 3020, 3030, 3040, 4010, 5010, 5020, 5030, 5040, 5050, 6010, 6020, 6030, 8010)
                    .contains(order.getStatus());
        }
        if (!mutation && qualifications.isPrintCancellationHistory(order, pkg)) editable = false;
        if (mutation && !editable) throw new BusinessException(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED);
        return new PrintInfoContext(order, pkg, batchStatus, editable && !processing,
                com.yigongbao.common.constant.PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery()));
    }

    /**
     * 校验当前用户是该订单的指定设计师（委托 DesignQueryHelper）
     */
    private void checkIsAssignedDesigner(OrderMainEntity order) {
        designQueryHelper.checkIsAssignedDesigner(order);
    }

    /**
     * 打印信息实体转 VO
     */
    private DesignProductVO toVO(DesignProductEntity entity) {
        DesignProductVO vo = new DesignProductVO();
        BeanUtils.copyProperties(entity, vo);
        return vo;
    }
}
