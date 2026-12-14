package com.yigongbao.module.basic.bodyPart.mapper;

import com.yigongbao.module.basic.bodyPart.entity.BodyPartCategory;
import com.yigongbao.module.basic.bodyPart.vo.OrderCategoryVO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BodyPartCategoryMapper {
    String ACTIVE_CATEGORY = """
            FROM sys_dict d
            JOIN sys_dict g ON g.id = d.parent_id AND g.parent_id = 0 AND g.dict_code = '13'
                AND g.status = 1 AND g.is_deleted = 0
                AND d.status = 1 AND d.is_deleted = 0 AND TRIM(d.dict_name) != ''
            """;

    String ACTIVE_RELATION = ACTIVE_CATEGORY + """
            JOIN rebuild_body_part_category r ON r.category_code = d.dict_code
            JOIN rebuild_body_part b ON b.id = r.body_part_id AND b.status = 1 AND b.is_deleted = 0
            """;

    @Select("""
            <script>
            SELECT body_part_id, category_code FROM rebuild_body_part_category
            <if test="bodyPartId != null">WHERE body_part_id = #{bodyPartId}</if>
            ORDER BY body_part_id, category_code
            </script>
            """)
    List<BodyPartCategory> selectConfigured(@Param("bodyPartId") Long bodyPartId);

    @Select("SELECT category_code FROM rebuild_body_part_category WHERE body_part_id = #{bodyPartId} FOR UPDATE")
    List<String> selectConfiguredCodesForUpdate(@Param("bodyPartId") Long bodyPartId);

    @Select("SELECT b.id AS body_part_id, d.dict_code AS category_code, d.dict_name AS category_name " + ACTIVE_RELATION + """
            WHERE EXISTS (SELECT 1 FROM rebuild_project p
                          WHERE p.body_part_id = b.id AND p.category_code = d.dict_code
                            AND p.status = 1 AND p.is_deleted = 0 AND (p.parent_id IS NULL OR p.parent_id = 0))
            ORDER BY b.sort, b.id, d.sort, d.id
            """)
    List<OrderCategoryVO> selectOrderCategories();

    @Select("SELECT EXISTS (SELECT 1 " + ACTIVE_RELATION
            + "WHERE b.id = #{bodyPartId} AND d.dict_code = #{categoryCode})")
    boolean isCategoryAllowed(@Param("bodyPartId") Long bodyPartId, @Param("categoryCode") String categoryCode);

    @Select("<script>SELECT d.dict_code " + ACTIVE_CATEGORY + """
            WHERE d.dict_code IN
            <foreach collection="codes" item="code" open="(" separator="," close=")">#{code}</foreach>
            FOR UPDATE
            </script>
            """)
    List<String> selectActiveCodesForUpdate(@Param("codes") List<String> codes);

    @Delete("DELETE FROM rebuild_body_part_category WHERE body_part_id = #{bodyPartId}")
    void deleteByBodyPartId(@Param("bodyPartId") Long bodyPartId);

    @Delete("""
            <script>
            DELETE FROM rebuild_body_part_category WHERE body_part_id = #{bodyPartId} AND category_code IN
            <foreach collection="codes" item="code" open="(" separator="," close=")">#{code}</foreach>
            </script>
            """)
    void deleteCodes(@Param("bodyPartId") Long bodyPartId, @Param("codes") List<String> codes);

    @Insert("""
            <script>
            INSERT INTO rebuild_body_part_category (body_part_id, category_code) VALUES
            <foreach collection="codes" item="code" separator=",">(#{bodyPartId}, #{code})</foreach>
            </script>
            """)
    void insertCodes(@Param("bodyPartId") Long bodyPartId, @Param("codes") List<String> codes);
}
