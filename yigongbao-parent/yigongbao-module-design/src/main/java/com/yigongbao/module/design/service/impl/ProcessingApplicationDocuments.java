package com.yigongbao.module.design.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.enums.FileBizTypeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import com.yigongbao.module.design.helper.ProcessingApplicationExcelBuilder;
import com.yigongbao.module.design.helper.ProcessingApplicationSnapshot;
import com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper;
import com.yigongbao.module.design.vo.ProcessingApplicationDocumentVO;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Slf4j
class ProcessingApplicationDocuments {
    private final ProcessingApplicationDocumentMapper mapper;
    private final FileService files;
    private final ProcessingApplicationExcelBuilder excel;
    private final TransactionTemplate independent;

    ProcessingApplicationDocuments(ProcessingApplicationDocumentMapper mapper, FileService files,
                                   ProcessingApplicationExcelBuilder excel, PlatformTransactionManager transactions) {
        this.mapper = mapper;
        this.files = files;
        this.excel = excel;
        this.independent = new TransactionTemplate(transactions);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    ProcessingApplicationDocumentEntity current(ProcessingApplicationEntity app) {
        if (app == null) return null;
        if ("ARCHIVED".equals(app.getStatus())) return exact(app, app.getArchivedDocumentId());
        return mapper.selectOne(new LambdaQueryWrapper<ProcessingApplicationDocumentEntity>()
                .eq(ProcessingApplicationDocumentEntity::getApplicationId, app.getId())
                .eq(ProcessingApplicationDocumentEntity::getRevision, app.getRevision()));
    }

    ProcessingApplicationDocumentEntity exact(ProcessingApplicationEntity app, Long documentId) {
        var doc = documentId == null ? null : mapper.selectById(documentId);
        if (doc == null || !doc.getApplicationId().equals(app.getId())) {
            throw new BusinessException("加工申请单文件不存在");
        }
        return doc;
    }

    // Caller holds the order and application locks for the entire render.
    ProcessingApplicationDocumentEntity ensure(ProcessingApplicationEntity app, String packageCode,
                                               ProcessingApplicationSnapshot snapshot) {
        var existing = current(app);
        if (existing != null) return existing;
        byte[] bytes = excel.build(snapshot);
        String filename = "加工申请单-" + packageCode + "-V" + app.getRevision() + ".xlsx";
        String bizType = FileBizTypeEnum.PROCESSING_APPLICATION_FILE.getDictCode();
        FileVO upload = independent.execute(tx -> files.uploadBytes(bytes, filename, bizType));
        if (upload == null || upload.getId() == null) throw new BusinessException("加工申请单文件上传失败");
        String fileId = upload.getId();
        // Keep the upload record committed so storage cleanup can still retrieve its object key after rollback.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        independent.executeWithoutResult(tx -> {
                            if (mapper.selectCount(new LambdaQueryWrapper<ProcessingApplicationDocumentEntity>()
                                    .eq(ProcessingApplicationDocumentEntity::getFileId, fileId)) == 0) {
                                files.deleteById(fileId);
                            }
                        });
                    } catch (RuntimeException e) {
                        log.error("加工申请单回滚文件清理失败: fileId={}", fileId, e);
                    }
                }
            }
        });
        var doc = new ProcessingApplicationDocumentEntity();
        doc.setApplicationId(app.getId());
        doc.setRevision(app.getRevision());
        doc.setTemplateVersion(ProcessingApplicationExcelBuilder.TEMPLATE_VERSION);
        doc.setGeneratedAt(LocalDateTime.now());
        doc.setFileId(fileId);
        mapper.insert(doc);
        independent.executeWithoutResult(tx -> files.linkFile(fileId, bizType, doc.getId()));
        return doc;
    }

    ProcessingApplicationDocumentVO view(ProcessingApplicationDocumentEntity doc) {
        if (doc == null) return null;
        FileVO file = independent.execute(tx -> files.getById(doc.getFileId()));
        if (file == null) throw new BusinessException("加工申请单关联文件不存在");
        return new ProcessingApplicationDocumentVO(doc.getId(), doc.getRevision(), file.getFileName(),
                file.getFileUrl(), file.getDownloadUrl());
    }

    void download(ProcessingApplicationDocumentEntity doc, HttpServletResponse response) throws IOException {
        files.download(doc.getFileId(), response);
    }
}
