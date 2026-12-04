package com.yigongbao.module.backup.restore.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.backup.restore.entity.RestoreObjectEntity;
import org.apache.ibatis.annotations.Mapper;

/** 恢复对象证据数据库访问。 */
@Mapper
public interface RestoreObjectMapper extends BaseMapper<RestoreObjectEntity> {}
