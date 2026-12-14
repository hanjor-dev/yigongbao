package com.yigongbao.module.basic.file.service;

import com.yigongbao.common.util.OrderDisplayCodes;
import com.yigongbao.module.basic.file.vo.FileVO;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.BeanUtils;

public final class OrderFileDisplay {
    private OrderFileDisplay() {}

    public static boolean containsCode(String value, String code) {
        if (value == null || code == null || code.isBlank()) return false;
        if (value.contains(code)) return true;
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8).contains(code);
        } catch (IllegalArgumentException invalidEncoding) {
            return true;
        }
    }

    public static String url(FileService service, String url, String fileId, String displayFilename, String realCode) {
        return downloadLink(service, url, url, fileId, displayFilename, realCode);
    }

    public static String downloadLink(FileService service, String url, String originalUrl, String fileId,
                                      String displayFilename, String realCode) {
        if (!containsCode(url, realCode)) return url;
        return service.createDisplayUrl(fileId, originalUrl, displayFilename);
    }

    public static String preview(FileService service, String url, String fileId, String displayFilename, String realCode) {
        if (!containsCode(url, realCode)) return url;
        return service.createDisplayPreviewUrl(fileId, url, displayFilename, false);
    }

    public static FileVO project(FileService service, FileVO file, String realCode, String publicCode) {
        if (file == null) return null;
        FileVO view = new FileVO();
        BeanUtils.copyProperties(file, view);
        view.setFileName(OrderDisplayCodes.fileName(file.getFileName(), realCode, publicCode));
        view.setFilePath(OrderDisplayCodes.fileName(file.getFilePath(), realCode, publicCode));
        view.setFileUrl(preview(service, file.getFileUrl(), file.getId(), view.getFileName(), realCode));
        String download = file.getDownloadUrl();
        if (download == null && file.getFileUrl() != null && (containsCode(file.getFileUrl(), realCode)
                || !java.util.Objects.equals(view.getFileName(), file.getFileName()))) {
            view.setDownloadUrl(service.createDisplayUrl(file.getId(), file.getFileUrl(), view.getFileName()));
        } else {
            view.setDownloadUrl(download == null ? view.getFileUrl() :
                    downloadLink(service, download, file.getFileUrl(), file.getId(), view.getFileName(), realCode));
        }
        if (containsCode(file.getThUrl(), realCode)) {
            view.setThUrl(service.createDisplayPreviewUrl(file.getId(), file.getFileUrl(), view.getFileName(), true));
        }
        return view;
    }
}
