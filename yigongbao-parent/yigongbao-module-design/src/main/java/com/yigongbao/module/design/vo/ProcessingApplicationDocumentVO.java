package com.yigongbao.module.design.vo;
import java.time.LocalDateTime;

public record ProcessingApplicationDocumentVO(Long documentId, int revision, String fileName,
                                               String previewUrl, String downloadUrl, String source,
                                               LocalDateTime generatedAt, String operatorName, boolean confirmed) {
    public ProcessingApplicationDocumentVO(Long documentId, int revision, String fileName, String previewUrl, String downloadUrl) {
        this(documentId, revision, fileName, previewUrl, downloadUrl, "GENERATED", null, null, false);
    }

    public ProcessingApplicationDocumentVO {
        if (source == null) source = "GENERATED";
        if (downloadUrl == null || downloadUrl.isBlank()) {
            downloadUrl = previewUrl;
        }
    }
}
