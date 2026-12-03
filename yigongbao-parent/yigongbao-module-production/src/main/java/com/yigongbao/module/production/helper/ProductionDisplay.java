package com.yigongbao.module.production.helper;

import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.helper.DesignDisplayFiles;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.production.product.vo.ProductionProductVO;
import com.yigongbao.module.production.product.mapper.ProductionProductModelMapper.ModelFile;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** 根据已关联的正式订单和设计包生成页面与文档使用的编号。 */
public final class ProductionDisplay {
    private ProductionDisplay() {}

    public static String code(OrderMainEntity order) {
        return order == null ? null : order.getPublicOrderCode();
    }

    public static Map<Long, DesignPackageEntity> packages(DesignPackageMapper mapper, Collection<ProductionRecordEntity> cards) {
        var ids = cards.stream().map(ProductionRecordEntity::getDesignPackageId).filter(Objects::nonNull).distinct().toList();
        return ids.isEmpty() ? java.util.Collections.emptyMap() : mapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(DesignPackageEntity::getId, p -> p));
    }

    public static ProductionProductVO projectNames(ProductionProductVO product, OrderMainEntity order) {
        product.setFileName(DesignDisplayFiles.fileName(order, product.getFileName()));
        product.setProductName(DesignDisplayFiles.fileName(order, product.getProductName()));
        return product;
    }

    public static List<ProductionProductVO> projectProducts(List<ProductionProductVO> products,
                                                            List<ModelFile> models, OrderMainEntity order) {
        var namesByProduct = models.stream().collect(Collectors.groupingBy(ModelFile::productId,
                Collectors.mapping(ModelFile::fileName, Collectors.toList())));
        for (var product : products) {
            projectNames(product, order);
            var names = namesByProduct.get(product.getId());
            if (names == null) {
                String name = product.getFileName();
                product.setModelFileNames(name == null || name.isBlank() ? List.of() : List.of(name));
            } else {
                product.setModelFileNames(names.stream().map(name -> DesignDisplayFiles.fileName(order, name))
                        .filter(name -> name != null && !name.isBlank()).toList());
            }
        }
        return products;
    }
}
