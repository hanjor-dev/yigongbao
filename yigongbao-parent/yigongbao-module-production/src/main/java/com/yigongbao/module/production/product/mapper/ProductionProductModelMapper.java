package com.yigongbao.module.production.product.mapper;

import com.yigongbao.module.design.entity.DesignProductFileEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ProductionProductModelMapper {

    record ModelFile(Long productId, String fileName) {}

    @Select("""
        SELECT m.production_product_id AS productId, m.file_name AS fileName
        FROM production_product p
        JOIN production_product_model m ON m.production_product_id = p.id
        WHERE p.production_record_id = #{recordId} AND p.is_deleted = 0
        ORDER BY p.id, m.sort_order, m.print_file_id
        """)
    List<ModelFile> listFilesForRecord(@Param("recordId") Long recordId);

    @Select("""
        <script>
        SELECT production_product_id AS productId, file_name AS fileName
        FROM production_product_model
        WHERE production_product_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        ORDER BY production_product_id, sort_order, print_file_id
        </script>
        """)
    List<ModelFile> listFilesForProducts(@Param("ids") List<Long> ids);

    /** 按设计文件顺序冻结一件成品的全部模型，旧生产件追溯列仅在历史迁移时填写。 */
    @Insert("""
        <script>
        INSERT INTO production_product_model
            (production_product_id, design_product_id, print_file_id, file_name, sort_order)
        VALUES
        <foreach collection="files" item="file" index="pos" separator=",">
            (#{productId}, #{designId}, #{file.packageFileId}, #{file.packageFileName}, #{pos})
        </foreach>
        </script>
        """)
    void insertForProduct(@Param("productId") Long productId, @Param("designId") Long designId,
                          @Param("files") List<DesignProductFileEntity> files);
}
