package com.yigongbao.module.basic.bodyPart.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.basic.bodyPart.entity.BodyPartEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 重建部位 Mapper
 *
 * @author hanjor
 * @date 2026-03-23
 */
@Mapper
public interface BodyPartMapper extends BaseMapper<BodyPartEntity> {
    @Select("SELECT * FROM rebuild_body_part WHERE id = #{id} AND is_deleted = 0 FOR UPDATE")
    BodyPartEntity selectForUpdate(@Param("id") Long id);
}
