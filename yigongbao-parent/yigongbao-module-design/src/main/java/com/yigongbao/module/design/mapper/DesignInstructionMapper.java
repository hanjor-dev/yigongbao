package com.yigongbao.module.design.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.design.entity.DesignInstructionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

/**
 * 指令单 Mapper
 *
 * @author hanjor
 * @date 2026-04-15
 */
@Mapper
public interface DesignInstructionMapper extends BaseMapper<DesignInstructionEntity> {
    @Update("""
            UPDATE design_instruction SET source_stale=1, is_confirmed=0, confirm_time=NULL
            WHERE id IN (SELECT id FROM (
                SELECT id, ROW_NUMBER() OVER (ORDER BY version_seq DESC, id DESC) AS version_rank
                FROM design_instruction WHERE package_id=#{packageId} AND is_deleted=0
            ) ranked WHERE version_rank=1)
            """)
    int invalidateLatest(Long packageId);
}
