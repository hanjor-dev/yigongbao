package com.yigongbao.module.design.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record ProcessingApplicationVO(Long id, int revision, String status, Long orderId, Long packageId,
                                      String packageCode, Long batchId, Header header,
                                      @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime deliveryTime,
                                      String processingRequirements, String postalAddress, List<Material> materialOptions,
                                      List<PackageFile> files, List<Item> items, boolean editable,
                                      ProcessingApplicationDocumentVO document) {
    public record Header(String orderCode, String orgName, String areaName, String operatorName,
                         LocalDate orderDate, String hospitalName, String operatorPhone, String productName,
                         String preparerName, LocalDate preparedDate) {}
    public record Material(String code, String name) {}
    public record PackageFile(Long id, String fileName, String fileExt, boolean productionModel) {}
    public record Item(Long id, Long packageFileId, String fileName, String materialCode,
                       String materialName, Integer quantity, String remark) {}
}
