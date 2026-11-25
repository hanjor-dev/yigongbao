package com.yigongbao.module.design.vo;

public record ProcessingApplicationDocumentVO(Long documentId, int revision, String fileName,
                                               String previewUrl, String downloadUrl) {
    public ProcessingApplicationDocumentVO {
        if (downloadUrl == null || downloadUrl.isBlank()) {
            downloadUrl = previewUrl;
        }
    }
}
