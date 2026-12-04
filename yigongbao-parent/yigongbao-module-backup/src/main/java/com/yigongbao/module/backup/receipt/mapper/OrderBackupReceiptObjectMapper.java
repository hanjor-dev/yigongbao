package com.yigongbao.module.backup.receipt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptObjectEntity;
import org.apache.ibatis.annotations.Mapper;

/** 备份凭证对象明细数据访问器。 */
@Mapper
public interface OrderBackupReceiptObjectMapper extends BaseMapper<OrderBackupReceiptObjectEntity> {
}
