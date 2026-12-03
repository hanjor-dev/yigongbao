package com.yigongbao.module.design.service.impl;
import com.yigongbao.module.design.helper.DesignDisplayFiles;
import com.yigongbao.common.entity.OrderMainEntity;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Locale;
import java.util.List;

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
import org.springframework.web.multipart.MultipartFile;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ProcessingApplicationDocuments {
    private final ProcessingApplicationDocumentMapper mapper;
    private static final String BIZ_TYPE = FileBizTypeEnum.PROCESSING_APPLICATION_FILE.getDictCode();
    private final FileService files;
    private final ProcessingApplicationExcelBuilder excel;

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
        if (snapshot.header().orderCode() == null || snapshot.header().orderCode().isBlank()) {
            throw new BusinessException("无法取得加工申请单的订单展示编号");
        }
        String patient = snapshot.header().productName();
        String prefix = patient == null || patient.isBlank() ? packageCode : patient.strip();
        if (prefix == null || prefix.isBlank()) throw new BusinessException("无法取得加工申请单的文件名");
        byte[] bytes = excel.build(snapshot);
        String filename = prefix.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_") + "-加工申请单.xlsx";
        return register(app, files.uploadTransactionalBytes(bytes, filename, BIZ_TYPE), "GENERATED",
                ProcessingApplicationExcelBuilder.TEMPLATE_VERSION, null);
    }

    ProcessingApplicationDocumentEntity manual(ProcessingApplicationEntity app, MultipartFile file, String operator) {
        String name = file == null ? null : file.getOriginalFilename();
        if (name == null || file.isEmpty() || !name.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw new BusinessException("请选择非空的 Excel 文件（.xlsx）");
        }
        return register(app, files.uploadTransactionalFile(file, BIZ_TYPE), "MANUAL", "MANUAL", operator);
    }

    List<ProcessingApplicationDocumentVO> history(OrderMainEntity order, ProcessingApplicationEntity app) {
        var versions = mapper.selectList(new LambdaQueryWrapper<ProcessingApplicationDocumentEntity>()
                .eq(ProcessingApplicationDocumentEntity::getApplicationId, app.getId())
                .orderByDesc(ProcessingApplicationDocumentEntity::getRevision));
        if (versions.isEmpty()) return List.of();
        var byId = files.listByIds(versions.stream().map(ProcessingApplicationDocumentEntity::getFileId).distinct().toList())
                .stream().collect(Collectors.toMap(FileVO::getId, Function.identity()));
        return versions.stream().map(doc -> view(doc, DesignDisplayFiles.project(files, order, byId.get(doc.getFileId())))).toList();
    }

    private ProcessingApplicationDocumentEntity register(ProcessingApplicationEntity app, FileVO upload,
                                                          String source, String template, String operator) {
        if (upload == null || upload.getId() == null) throw new BusinessException("加工申请单文件上传失败");
        String fileId = upload.getId();
        var doc = new ProcessingApplicationDocumentEntity();
        doc.setApplicationId(app.getId());
        doc.setRevision(app.getRevision());
        doc.setTemplateVersion(template);
        doc.setSource(source);
        doc.setOperatorName(operator);
        doc.setGeneratedAt(LocalDateTime.now());
        doc.setFileId(fileId);
        mapper.insert(doc);
        files.linkFile(fileId, BIZ_TYPE, doc.getId());
        return doc;
    }

    ProcessingApplicationDocumentVO view(OrderMainEntity order, ProcessingApplicationDocumentEntity doc) {
        if (doc == null) return null;
        return view(doc, DesignDisplayFiles.project(files, order, files.getById(doc.getFileId())));
    }

    private ProcessingApplicationDocumentVO view(ProcessingApplicationDocumentEntity doc, FileVO file) {
        if (file == null) throw new BusinessException("加工申请单关联文件不存在");
        return new ProcessingApplicationDocumentVO(doc.getId(), doc.getRevision(), file.getFileName(),
                file.getFileUrl(), file.getDownloadUrl(), doc.getSource(), doc.getGeneratedAt(), doc.getOperatorName(), doc.getConfirmedAt() != null);
    }

    ProcessingApplicationDocumentVO confirm(OrderMainEntity order, ProcessingApplicationDocumentEntity doc) {
        if (doc.getConfirmedAt() == null) {
            doc.setConfirmedAt(LocalDateTime.now());
            if (mapper.updateById(doc) != 1) throw new BusinessException("加工申请单版本已变化，请刷新");
        }
        return view(order, doc);
    }

    void download(OrderMainEntity order, ProcessingApplicationDocumentEntity doc, HttpServletResponse response) throws IOException {
        var file = files.getById(doc.getFileId());
        String name = file == null ? null : DesignDisplayFiles.fileName(order, file.getFileName());
        if (name == null || name.isBlank()) throw new BusinessException("无法取得加工申请单文件名");
        files.download(doc.getFileId(), name, response);
    }
}
