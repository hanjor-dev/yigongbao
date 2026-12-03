package com.yigongbao.module.basic.file.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.basic.file.entity.FileDetail;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.util.List;

/**
 * 文件记录 Mapper
 * 继承 MyBatis-Plus BaseMapper，提供基础的 CRUD 能力
 * 高级操作（save/update/delete by url）由 FileRecorderService 通过 ServiceImpl 提供
 *
 * @author hanjor
 * @date 2026-03-25
 */
@Mapper
public interface FileDetailMapper extends BaseMapper<FileDetail> {
    record FileOrder(String fileKey, Long orderId, String realCode, String publicCode, String packageCode,
                     Integer packageSeq) {
        // 指令单按文件 ID 关联，生产流转卡按登记 URL 关联。归并时统一使用原文件 ID。
        public FileOrder forFile(String id) {
            return new FileOrder(id, orderId, realCode, publicCode, packageCode, packageSeq);
        }
    }

    List<FileOrder> selectFileOrders(@Param("ids") List<String> ids, @Param("kind") String kind);

    List<FileOrder> selectFlowCardOrders(@Param("urls") List<String> urls);

    /**
     * 恢复场景需要识别被逻辑删除的历史文件记录，随后由 MyBatis-Plus 更新为有效状态。
     * 常规查询仍使用 BaseMapper，以保证默认逻辑删除隔离不变。
     */
    @Select("SELECT * FROM file_detail WHERE id = #{id} LIMIT 1")
    FileDetail selectIncludingDeleted(@Param("id") String id);

    /** 恢复提交事务锁定文件身份，防止校验后被其他订单接管。 */
    @Select("SELECT * FROM file_detail WHERE id = #{id} LIMIT 1 FOR UPDATE")
    FileDetail selectIncludingDeletedForUpdate(@Param("id") String id);

    @Select("<script>SELECT * FROM file_detail WHERE id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    List<FileDetail> selectIncludingDeletedBatch(@Param("ids") List<String> ids);

    @Select("<script>SELECT * FROM file_detail WHERE id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach> FOR UPDATE</script>")
    List<FileDetail> selectIncludingDeletedBatchForUpdate(@Param("ids") List<String> ids);

    /** 恢复历史文件时撤销逻辑删除标记；业务字段仍通过 BaseMapper 更新。 */
    @Update("UPDATE file_detail SET is_deleted = 0, update_time = CURRENT_TIMESTAMP(3) WHERE id = #{id}")
    int revive(@Param("id") String id);
}
