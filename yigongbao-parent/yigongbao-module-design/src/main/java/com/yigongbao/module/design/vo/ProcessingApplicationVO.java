package com.yigongbao.module.design.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record ProcessingApplicationVO(Long id, int revision, String status, Long orderId, Long packageId,
                                      String packageCode, Long batchId, Header header, Integer isPostal,
                                      @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime deliveryTime,
                                      String processingRequirements, String postalAddress, List<Material> materialOptions,
                                      List<PackageFile> files, List<Item> items, boolean editable,
                                      ProcessingApplicationDocumentVO document, boolean headerNeedsConfirmation,
                                      List<PrintInfoProductVO> products, List<DictOptionVO> materials, List<ColorGroupVO> colorGroups,
                                      List<HistoricalProduct> historicalProducts) {
    /** 无加工申请单的旧包，保留原产品行数量及其实际关联模型。 */
    public record HistoricalProduct(String id, String productCategoryName, String productName, String specName,
                                    String materialName, String colorName, Integer quantity, List<String> modelNames) {}
    public record Header(String orderCode, String orgName, String areaName, String operatorName,
                         LocalDate orderDate, String hospitalName, String operatorPhone, String productName,
                         String preparerName, LocalDate preparedDate, Integer isUrgent) {}
    public record Material(String code, String name) {}
    public record PackageFile(Long id, String fileName, String fileExt, boolean productionModel) {}
    public record Item(Long id, Long packageFileId, String fileName, String materialCode,
                       String materialName, Integer quantity, String remark, String groupKey, String productCategory, String productCategoryName,
                       Long productId, String productName, Long specId, String specName, String colorCode, String colorName) {
        public Item(Long id, Long packageFileId, String fileName, String materialCode, String materialName, Integer quantity, String remark) {
            this(id, packageFileId, fileName, materialCode, materialName, quantity, remark, null, null, null, null, null, null, null, null, null);
        }
        public String combinedMaterialName() {
            return colorName == null ? materialName : colorName + materialName;
        }
    }
}
