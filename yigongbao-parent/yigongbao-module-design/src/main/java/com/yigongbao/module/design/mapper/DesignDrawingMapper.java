package com.yigongbao.module.design.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.design.entity.DesignDrawingEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

/**
 * 图纸 Mapper
 *
 * @author hanjor
 * @date 2026-04-15
 */
@Mapper
public interface DesignDrawingMapper extends BaseMapper<DesignDrawingEntity> {
    @Update("""
            UPDATE design_drawing SET source_stale=1, is_confirmed=0, confirm_time=NULL
            WHERE id IN (SELECT id FROM (
                SELECT id, ROW_NUMBER() OVER (PARTITION BY product_category ORDER BY version_seq DESC, id DESC) AS version_rank
                FROM design_drawing WHERE package_id=#{packageId} AND is_deleted=0
            ) ranked WHERE version_rank=1)
            """)
    int invalidateLatest(Long packageId);
}
