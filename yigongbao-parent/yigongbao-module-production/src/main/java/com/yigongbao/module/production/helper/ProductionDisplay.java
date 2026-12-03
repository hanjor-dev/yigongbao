package com.yigongbao.module.production.helper;

import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.helper.DesignDisplayFiles;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.production.product.vo.ProductionProductVO;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;

import java.util.Collection;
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
}
