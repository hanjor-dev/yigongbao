package com.yigongbao.module.design.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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

    public ProcessingPackageData(ProcessingApplicationMapper applications, ProcessingApplicationDocumentMapper documents,
                                 ProcessingApplicationItemMapper items, FileService files, PlatformTransactionManager manager) {
        this.applications = applications;
        this.documents = documents;
        this.items = items;
        this.files = files;
        this.independent = new TransactionTemplate(manager);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public record Summary(int count, boolean complete, boolean archived, Set<Long> filledFiles,
                          ProcessingApplicationDocumentVO document) {}

    public Map<Long, Summary> summaries(OrderMainEntity order, Map<Long, List<DesignPackageFileEntity>> packageFiles) {
        if (packageFiles.isEmpty()) return Map.of();
        var apps = applications.selectList(new LambdaQueryWrapper<ProcessingApplicationEntity>()
                .eq(ProcessingApplicationEntity::getOrderId, order.getId())
                .in(ProcessingApplicationEntity::getPackageId, packageFiles.keySet()));
        if (apps.isEmpty()) return Map.of();
        var savedRows = items.selectList(new LambdaQueryWrapper<ProcessingApplicationItemEntity>()
                .in(ProcessingApplicationItemEntity::getApplicationId, apps.stream().map(ProcessingApplicationEntity::getId).toList())
                .orderByAsc(ProcessingApplicationItemEntity::getSortOrder));
        var byApplication = savedRows.stream().collect(Collectors.groupingBy(ProcessingApplicationItemEntity::getApplicationId));
        var documentIds = apps.stream().filter(a -> "ARCHIVED".equals(a.getStatus()))
                .map(ProcessingApplicationEntity::getArchivedDocumentId).filter(Objects::nonNull).toList();
        var docs = documentIds.isEmpty() ? List.<ProcessingApplicationDocumentEntity>of() : documents.selectBatchIds(documentIds);
        var byId = docs.stream().collect(Collectors.toMap(ProcessingApplicationDocumentEntity::getId, Function.identity()));
        var byFileId = docs.isEmpty() ? Map.<String, FileVO>of() : files.listByIds(
                docs.stream().map(ProcessingApplicationDocumentEntity::getFileId).distinct().toList()).stream()
                .collect(Collectors.toMap(FileVO::getId, Function.identity()));
        Map<Long, Summary> result = new HashMap<>();
        for (var app : apps) {
            var rows = byApplication.getOrDefault(app.getId(), List.of()).stream()
                    .map(ProcessingApplicationServiceImpl::toItem).toList();
            var models = packageFiles.get(app.getPackageId()).stream().map(ProcessingApplicationServiceImpl::toPackageFile).toList();
            boolean complete = true;
            try {
                ProcessingApplicationServiceImpl.validateComplete("", Objects.equals(order.getIsPostal(), 1),
                        app.getDeliveryTime(), app.getPostalAddress(), models, rows);
            } catch (BusinessException e) {
                complete = false;
            }
            var filled = rows.stream().filter(i -> i.materialCode() != null && i.quantity() != null && i.quantity() > 0)
                    .map(Item::packageFileId).filter(Objects::nonNull).collect(Collectors.toSet());
            boolean archived = "ARCHIVED".equals(app.getStatus());
            var doc = archived && app.getArchivedDocumentId() != null ? byId.get(app.getArchivedDocumentId()) : null;
            var file = doc == null || !Objects.equals(doc.getApplicationId(), app.getId()) ? null : byFileId.get(doc.getFileId());
            var summary = file == null ? null : new ProcessingApplicationDocumentVO(doc.getId(), doc.getRevision(),
                    file.getFileName(), file.getFileUrl(), file.getDownloadUrl());
            result.put(app.getPackageId(), new Summary(rows.size(), complete, archived, filled, summary));
        }
        return result;
    }

    /** 调用方持有主单行锁，锁顺序与草稿保存、设计完成一致。 */
    void removeDraft(Long packageId) {
        var app = applications.selectOne(new LambdaQueryWrapper<ProcessingApplicationEntity>()
                .eq(ProcessingApplicationEntity::getPackageId, packageId).last("FOR UPDATE"));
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
