package com.yigongbao.module.design.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ProcessingApplicationDocumentMapper extends BaseMapper<ProcessingApplicationDocumentEntity> {
    @Select("""
            <script>
            SELECT * FROM design_processing_application_document WHERE is_deleted=0 AND
            <foreach collection="apps" item="app" open="(" separator=" OR " close=")">
              (application_id=#{app.id} AND
                <choose>
                  <when test='app.status == "ARCHIVED"'>id=#{app.archivedDocumentId}</when>
                  <otherwise>revision=#{app.revision}</otherwise>
                </choose>)
            </foreach>
            </script>
            """)
    List<ProcessingApplicationDocumentEntity> selectCurrent(@Param("apps") List<ProcessingApplicationEntity> apps);
}
