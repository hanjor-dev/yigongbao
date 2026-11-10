package com.yigongbao.module.backup.identity.mapper;

import com.yigongbao.module.system.user.entity.UserEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/** 账号备份专用查询，显式包含逻辑删除行以传递删除事件。 */
@Mapper
public interface BackupAccountMapper {

    @Select("SELECT * FROM sys_user ORDER BY COALESCE(update_time, create_time) DESC, id DESC LIMIT 1")
    UserEntity selectHighWatermark();

    /** 按来源更新时间和主键组成的稳定游标查询，返回数量由服务层限制为最多501。 */
    @Select("""
            <script>
            SELECT * FROM sys_user
            <where>
              <if test="updateTime != null and id != null">
                (COALESCE(update_time, create_time) &gt; #{updateTime}
                 OR (COALESCE(update_time, create_time) = #{updateTime} AND id &gt; #{id}))
              </if>
              <if test="highWatermarkTime != null and highWatermarkId != null">
                AND (COALESCE(update_time, create_time) &lt; #{highWatermarkTime}
                 OR (COALESCE(update_time, create_time) = #{highWatermarkTime} AND id &lt;= #{highWatermarkId}))
              </if>
            </where>
            ORDER BY COALESCE(update_time, create_time) ASC, id ASC
            LIMIT #{limit}
            </script>
            """)
    List<UserEntity> selectIncremental(@Param("updateTime") LocalDateTime updateTime,
                                       @Param("id") Long id,
                                       @Param("highWatermarkTime") LocalDateTime highWatermarkTime,
                                       @Param("highWatermarkId") Long highWatermarkId,
                                       @Param("limit") int limit);
}
