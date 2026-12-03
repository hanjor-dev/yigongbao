package com.yigongbao.module.design.service.impl;

import com.yigongbao.module.design.helper.DesignDisplayFiles;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignProductEntity;
import com.yigongbao.module.design.entity.DesignProductFileEntity;
import com.yigongbao.module.design.mapper.DesignProductMapper;
import com.yigongbao.module.design.service.DesignProductFileService;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.design.entity.DesignPackageFileEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationItemEntity;
import com.yigongbao.module.design.mapper.ProcessingApplicationMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationItemMapper;
import com.yigongbao.module.design.vo.ProcessingApplicationDocumentVO;
import com.yigongbao.module.design.vo.ProcessingApplicationVO.Item;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Slf4j
public class ProcessingPackageData {
    private final ProcessingApplicationMapper applications;
    private final ProcessingApplicationDocumentMapper documents;
    private final ProcessingApplicationItemMapper items;
    private final FileService files;
    private final TransactionTemplate independent;
    private final DesignProductMapper legacyProducts;
    private final DesignProductFileService legacyFiles;
    private final ProcessingModelFormats formats;
    private final ObjectMapper json;

    public ProcessingPackageData(ProcessingApplicationMapper applications, ProcessingApplicationDocumentMapper documents,
                                 ProcessingApplicationItemMapper items, FileService files, PlatformTransactionManager manager,
                                 DesignProductMapper legacyProducts, DesignProductFileService legacyFiles,
                                 ProcessingModelFormats formats, ObjectMapper json) {
        this.legacyProducts = legacyProducts;
        this.legacyFiles = legacyFiles;
        this.formats = formats;
        this.json = json;
        this.applications = applications;
        this.documents = documents;
        this.items = items;
        this.files = files;
        this.independent = new TransactionTemplate(manager);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public record Summary(int count, String issue, boolean locked, Set<Long> filledFiles,
                          ProcessingApplicationDocumentVO document, String status, Integer revision, boolean filled) {
        public Summary(int count, String issue, boolean locked, Set<Long> filledFiles, ProcessingApplicationDocumentVO document) {
            this(count, issue, locked, filledFiles, document, locked ? "ARCHIVED" : "EMPTY", 0, issue == null);
        }
        public boolean complete() { return issue == null; }
    }

    public Map<Long, Summary> summaries(OrderMainEntity order, List<DesignPackageEntity> packages,
                                        Map<Long, List<DesignPackageFileEntity>> packageFiles, boolean includeDocuments) {
        return summaries(order, packages, packageFiles, includeDocuments, Set.of());
    }

    public Map<Long, Summary> summaries(OrderMainEntity order, List<DesignPackageEntity> packages,
                                        Map<Long, List<DesignPackageFileEntity>> packageFiles, boolean includeDocuments,
                                        Set<Long> historicalPackages) {
        if (packages.isEmpty()) return Map.of();
        var byPackage = packages.stream().collect(Collectors.toMap(DesignPackageEntity::getId, Function.identity()));
        var apps = applications.selectList(new LambdaQueryWrapper<ProcessingApplicationEntity>()
                .eq(ProcessingApplicationEntity::getOrderId, order.getId())
                .in(ProcessingApplicationEntity::getPackageId, byPackage.keySet()));
        var savedRows = apps.isEmpty() ? List.<ProcessingApplicationItemEntity>of()
                : items.selectList(new LambdaQueryWrapper<ProcessingApplicationItemEntity>()
                        .in(ProcessingApplicationItemEntity::getApplicationId, apps.stream().map(ProcessingApplicationEntity::getId).toList())
                        .orderByAsc(ProcessingApplicationItemEntity::getSortOrder, ProcessingApplicationItemEntity::getId));
        var byApplication = savedRows.stream().collect(Collectors.groupingBy(ProcessingApplicationItemEntity::getApplicationId));
        var legacy = legacyIssuedSummaries(order.getId(), byPackage.keySet(), historicalPackages);
        var relevant = apps.stream().filter(a -> "ARCHIVED".equals(a.getStatus())
                ? includeDocuments && a.getArchivedDocumentId() != null
                : !legacy.containsKey(a.getPackageId())).toList();
        var current = relevant.isEmpty() ? Map.<Long, ProcessingApplicationDocumentEntity>of()
                : documents.selectCurrent(relevant).stream().collect(Collectors.toMap(
                        ProcessingApplicationDocumentEntity::getApplicationId, Function.identity()));
        var views = includeDocuments ? documentViews(order, current) : Map.<Long, ProcessingApplicationDocumentVO>of();
        var result = new HashMap<>(legacy);
        boolean hasDrafts = apps.stream().anyMatch(app -> !"ARCHIVED".equals(app.getStatus())
                && !historicalPackages.contains(app.getPackageId()) && !legacy.containsKey(app.getPackageId()));
        var province = hasDrafts ? ProcessingApplicationServiceImpl.province(order, applications) : null;
        var extensions = hasDrafts ? formats.auxiliaryExtensions() : Set.<String>of();
        for (var app : apps) {
            boolean archived = "ARCHIVED".equals(app.getStatus());
            boolean frozen = archived || historicalPackages.contains(app.getPackageId());
            if (!archived && legacy.containsKey(app.getPackageId())) continue;
            var rows = byApplication.getOrDefault(app.getId(), List.of()).stream()
                    .map(ProcessingApplicationServiceImpl::toItem).toList();
            String issue = null;
            if (!frozen) {
                var code = DesignDisplayFiles.packageCode(order, byPackage.get(app.getPackageId()));
                var models = packageFiles.getOrDefault(app.getPackageId(), List.of()).stream()
                        .map(file -> ProcessingApplicationServiceImpl.toPackageFile(file, extensions)).toList();
                try {
                    ProcessingApplicationServiceImpl.requireCurrentHeader(order, app, json, code, province);
                    ProcessingApplicationServiceImpl.validateComplete(code, Objects.equals(order.getIsPostal(), 1),
                            order.getPostalAddress(), models, rows);
                } catch (BusinessException ex) {
                    issue = ex.getMessage();
                }
            }
            var filled = rows.stream().filter(i -> i.materialCode() != null && i.quantity() != null && i.quantity() > 0)
                    .map(Item::packageFileId).filter(Objects::nonNull).collect(Collectors.toSet());
            boolean formFilled = issue == null;
            var document = current.get(app.getId());
            var view = views.get(app.getId());
            if (!frozen) {
                var prefix = "包 " + DesignDisplayFiles.packageCode(order, byPackage.get(app.getPackageId())) + "：";
                if (!Objects.equals(order.getExpectedDeliveryDate(), app.getDeliveryTime())
                        || !Objects.equals(order.getPostalAddress(), app.getPostalAddress())) {
                    if (issue == null) issue = prefix + "订单交付信息已变化，请重新生成加工申请单";
                }
                if (issue != null) view = null;
                else if (document == null || document.getConfirmedAt() == null)
                    issue = prefix + "请先确认当前版本的加工申请单文件";
            }
            result.put(app.getPackageId(), new Summary(rows.size(), issue, archived, filled, view,
                    app.getStatus(), app.getRevision(), formFilled));
        }
        for (var pkg : packages) {
            result.putIfAbsent(pkg.getId(), new Summary(0, "包 " + DesignDisplayFiles.packageCode(order, pkg) + "：请先填写并保存加工申请单",
                    false, Set.of(), null));
        }
        return result;
    }

    private Map<Long, ProcessingApplicationDocumentVO> documentViews(OrderMainEntity order, Map<Long, ProcessingApplicationDocumentEntity> current) {
        var docs = current.values();
        if (docs.isEmpty()) return Map.of();
        var byFileId = files.listByIds(docs.stream().map(ProcessingApplicationDocumentEntity::getFileId).distinct().toList())
                .stream().collect(Collectors.toMap(FileVO::getId, Function.identity()));
        Map<Long, ProcessingApplicationDocumentVO> result = new HashMap<>();
        for (var doc : docs) {
            var file = DesignDisplayFiles.project(files, order, byFileId.get(doc.getFileId()));
            if (file != null) result.put(doc.getApplicationId(), new ProcessingApplicationDocumentVO(
                    doc.getId(), doc.getRevision(), file.getFileName(), file.getFileUrl(), file.getDownloadUrl(),
                    doc.getSource(), doc.getGeneratedAt(), doc.getOperatorName(), doc.getConfirmedAt() != null));
        }
        return result;
    }

    /** 旧流程已投产的包以卡片为完成凭据，保留原打印产品数量与文件关联。 */
    private Map<Long, Summary> legacyIssuedSummaries(Long orderId, Set<Long> packageIds, Set<Long> historicalPackages) {
        var issued = new java.util.HashSet<>(applications.legacyIssuedPackages(orderId, packageIds));
        var history = packageIds.stream().filter(historicalPackages::contains).collect(Collectors.toSet());
        if (!history.isEmpty()) issued.addAll(applications.historicalLegacyPackages(orderId, history));
        if (issued.isEmpty()) return Map.of();
        var products = legacyProducts.selectList(new LambdaQueryWrapper<DesignProductEntity>()
                .eq(DesignProductEntity::getOrderId, orderId).in(DesignProductEntity::getPackageId, issued));
        var byPackage = products.stream().collect(Collectors.groupingBy(DesignProductEntity::getPackageId));
        var byProduct = legacyFiles.listByProductIds(products.stream().map(DesignProductEntity::getId).toList()).stream()
                .collect(Collectors.groupingBy(DesignProductFileEntity::getDesignProductId,
                        Collectors.mapping(DesignProductFileEntity::getPackageFileId, Collectors.toSet())));
        Map<Long, Summary> result = new HashMap<>();
        for (var id : issued) {
            var rows = byPackage.getOrDefault(id, List.of());
            var filled = rows.stream().flatMap(p -> byProduct.getOrDefault(p.getId(), Set.of()).stream())
                    .collect(Collectors.toSet());
            result.put(id, new Summary(rows.size(), null, true, filled, null));
        }
        return result;
    }

    /** 调用方持有主单行锁，锁顺序与草稿保存、设计完成一致。 */
    void removeDraft(Long orderId, Long packageId) {
        var app = applications.selectOne(new LambdaQueryWrapper<ProcessingApplicationEntity>()
                .eq(ProcessingApplicationEntity::getPackageId, packageId).last("FOR UPDATE"));
        if (app != null && !orderId.equals(app.getOrderId())) {
            throw new BusinessException("加工申请归属不符，无法删除数据包");
        }
        if (applications.packageIssued(packageId) || (app != null && "ARCHIVED".equals(app.getStatus()))) {
            throw new BusinessException("已归档或已投产的打印包无法删除");
        }
        if (app == null) return;
        var query = new LambdaQueryWrapper<ProcessingApplicationDocumentEntity>()
                .eq(ProcessingApplicationDocumentEntity::getApplicationId, app.getId());
        var previews = documents.selectList(query);
        documents.delete(query);
        items.delete(new LambdaQueryWrapper<ProcessingApplicationItemEntity>()
                .eq(ProcessingApplicationItemEntity::getApplicationId, app.getId()));
        applications.deleteById(app.getId());
        deleteAfterCommit(previews.stream().map(ProcessingApplicationDocumentEntity::getFileId).toList(), true);
    }

    void deletePackageFilesAfterCommit(List<String> fileIds) {
        deleteAfterCommit(fileIds.stream().filter(Objects::nonNull).distinct().toList(), false);
    }

    private void deleteAfterCommit(List<String> fileIds, boolean checkDocumentReferences) {
        if (fileIds.isEmpty()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                for (var fileId : fileIds) {
                    try {
                        independent.executeWithoutResult(tx -> {
                            if (!checkDocumentReferences || documents.selectCount(new LambdaQueryWrapper<ProcessingApplicationDocumentEntity>()
                                    .eq(ProcessingApplicationDocumentEntity::getFileId, fileId)) == 0) {
                                files.deleteById(fileId);
                            }
                        });
                    } catch (RuntimeException ex) {
                        log.error("打印包文件清理失败 fileId={}", fileId, ex);
                    }
                }
            }
        });
    }
}
