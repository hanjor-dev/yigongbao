package com.yigongbao.module.backup.restore.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.backup.restore.entity.RestoreSessionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 恢复会话数据库访问。 */
@Mapper
public interface RestoreSessionMapper extends BaseMapper<RestoreSessionEntity> {

    /**
     * 提交阶段锁定恢复会话，避免两个相同或不同幂等请求并发切换同一批业务文件关系。
     */
    @Select("SELECT * FROM order_restore_session WHERE restore_session_id = #{sessionId} LIMIT 1 FOR UPDATE")
    RestoreSessionEntity selectByRestoreSessionIdForUpdate(@Param("sessionId") String sessionId);
}
