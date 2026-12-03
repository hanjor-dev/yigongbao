package com.yigongbao.module.design.helper;

import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.service.OrderFileDisplay;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.common.util.OrderDisplayCodes;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.common.entity.OrderMainEntity;

/** Builds human-readable names after the caller has resolved the owning order. */
public final class DesignDisplayFiles {
    private DesignDisplayFiles() {}

    public static String packageCode(OrderMainEntity order, DesignPackageEntity pkg) {
        if (order == null || pkg == null || order.getId() == null || !order.getId().equals(pkg.getOrderId())) return null;
        var stored = pkg.getPackageCode();
        var publicCode = order.getPublicOrderCode();
        int separator = stored == null ? -1 : stored.lastIndexOf('-');
        String prefix = separator < 1 ? null : stored.substring(0, separator);
        boolean knownPrefix = prefix != null && (prefix.equals(order.getOrderCode()) || prefix.equals(publicCode));
        return OrderDisplayCodes.packageCode(publicCode, knownPrefix ? stored : null, pkg.getPackageSeq());
    }

    public static String packageName(OrderMainEntity order, DesignPackageEntity pkg) {
        String code = packageCode(order, pkg);
        if (code == null || pkg.getFileName() == null) return null;
        int dot = pkg.getFileName().lastIndexOf('.');
        return dot < 0 ? code : code + pkg.getFileName().substring(dot);
    }

    public static String fileName(OrderMainEntity order, String name) {
        return order == null ? null : OrderDisplayCodes.fileName(name, order.getOrderCode(), order.getPublicOrderCode());
    }

    public static String url(FileService service, OrderMainEntity order,
                             String url, String fileId, String displayName) {
        return order == null ? null : OrderFileDisplay.preview(
                service, url, fileId, displayName, order.getOrderCode());
    }

    public static String downloadUrl(FileService files, OrderMainEntity order, String originalUrl,
                                     String signedUrl, String fileId, String displayName) {
        if (order == null) return null;
        if (signedUrl != null) return OrderFileDisplay.downloadLink(files, signedUrl, originalUrl, fileId, displayName, order.getOrderCode());
        if (originalUrl == null || displayName == null) return null;
        return files.createDisplayUrl(fileId, originalUrl, displayName);
    }

    public static FileVO project(FileService service, OrderMainEntity order, FileVO file) {
        return order == null ? null : OrderFileDisplay.project(service, file,
                order.getOrderCode(), order.getPublicOrderCode());
    }

    public record DocumentFile(String fileId, String previewUrl, String downloadUrl) {}

    public static DocumentFile document(FileService files, OrderMainEntity order, String fileUrl, String storedId) {
        if (order == null || fileUrl == null) return new DocumentFile(storedId, null, null);
        if (!OrderFileDisplay.containsCode(fileUrl, order.getOrderCode())) {
            String download = files.generateDownloadUrl(fileUrl, null);
            if (!OrderFileDisplay.containsCode(download, order.getOrderCode())) {
                return new DocumentFile(storedId, fileUrl, download == null ? fileUrl : download);
            }
        }

        // The URL identifies the original object even after it is registered under a new file ID.
        FileVO file = files.getMetadataByUrl(fileUrl);
        if (file == null) return new DocumentFile(null, null, null);
        String name = fileName(order, file.getFileName());
        String id = file.getId();
        return new DocumentFile(id, files.createDisplayPreviewUrl(id, fileUrl, name, false),
                files.createDisplayUrl(id, fileUrl, name));
    }

    public static String requiredPackageCode(OrderMainEntity order, DesignPackageEntity pkg) {
        String code = packageCode(order, pkg);
        if (code == null || code.isBlank()) throw new BusinessException("无法取得该订单的数据包展示编号");
        return code;
    }
}
