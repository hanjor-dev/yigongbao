package com.yigongbao.module.backup.manifest;

import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.OrderAssetResolution;

import java.util.List;

/** 按文件资产类型解析订单关联；任何无法解释的关系都必须抛出异常。 */
public interface ManifestAssetResolver {
    String assetType();

    List<ManifestAsset> resolve(OrderMainEntity order);

    /** 默认解析器没有降级语义；显式支持者覆盖此方法返回结构化缺口。 */
    default OrderAssetResolution resolveWithGaps(OrderMainEntity order) {
        return new OrderAssetResolution(resolve(order), List.of());
    }

    /** 提交恢复事务使用；实现必须以 FOR UPDATE 锁定所读取的关系和文件行。 */
    OrderAssetResolution resolveWithGapsForUpdate(OrderMainEntity order);
}
