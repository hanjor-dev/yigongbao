package com.yigongbao.module.backup.restore.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.backup.restore.entity.RestorePlanEntity;
import org.apache.ibatis.annotations.Mapper;

/** 恢复计划数据库访问。 */
@Mapper
public interface RestorePlanMapper extends BaseMapper<RestorePlanEntity> {}
