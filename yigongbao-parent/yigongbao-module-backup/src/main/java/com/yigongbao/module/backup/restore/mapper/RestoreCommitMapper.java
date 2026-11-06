package com.yigongbao.module.backup.restore.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.backup.restore.entity.RestoreCommitEntity;
import org.apache.ibatis.annotations.Mapper;

/** 恢复提交幂等证据数据库访问。 */
@Mapper
public interface RestoreCommitMapper extends BaseMapper<RestoreCommitEntity> {}
