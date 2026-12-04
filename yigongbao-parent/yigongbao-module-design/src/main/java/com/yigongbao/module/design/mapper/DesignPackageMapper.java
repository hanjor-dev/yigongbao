package com.yigongbao.module.design.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 打印文件数据包 Mapper
 *
 * @author hanjor
 * @date 2026-04-15
 */
@Mapper
public interface DesignPackageMapper extends BaseMapper<DesignPackageEntity> {

    @Select("SELECT o.id FROM order_main o JOIN design_package p ON p.order_id=o.id WHERE p.id=#{id} FOR UPDATE")
    Long lockOrderForPackage(Long id);

    @Select("SELECT EXISTS(SELECT 1 FROM production_record WHERE design_package_id=#{id} AND is_deleted=0 FOR SHARE)")
    boolean hasIssuedCard(Long id);

    record SourceModification(Long packageId, java.time.LocalDateTime changedAt) {}

    @Select("""
            <script>
            SELECT p.id AS packageId, GREATEST(p.update_time,
                COALESCE((SELECT MAX(d.update_time) FROM design_product d
                    WHERE d.package_id=p.id AND d.is_deleted=0),p.update_time),
                COALESCE((SELECT MAX(s.update_time) FROM design_package_file_screenshot s
                    JOIN design_package_file f ON f.id=s.package_file_id
                    WHERE f.package_id=p.id AND s.is_deleted=0),p.update_time)) AS changedAt
            FROM design_package p WHERE p.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<SourceModification> selectSourceModifications(@Param("ids") Collection<Long> ids);

    record Association(Long packageId, Integer branch) {}

    String ASSOCIATIONS = """
            SELECT packageId, CASE
                WHEN medicalCard AND (processingCard OR applicationStatus IS NOT NULL) THEN 3
                WHEN processingCard THEN 2
                WHEN medicalCard THEN 1
                WHEN applicationStatus='ARCHIVED' THEN 2
                WHEN applicationStatus IS NOT NULL AND medicalDocs THEN 3
                WHEN applicationStatus IS NOT NULL THEN 2
                WHEN medicalDocs THEN 1 END AS branch
            FROM (SELECT p.id AS packageId,
                EXISTS(SELECT 1 FROM production_record r WHERE r.design_package_id=p.id AND r.order_id=p.order_id
                    AND r.is_deleted=0 AND r.order_type=1) AS medicalCard,
                EXISTS(SELECT 1 FROM production_record r WHERE r.design_package_id=p.id AND r.order_id=p.order_id
                    AND r.is_deleted=0 AND (r.order_type=2 OR r.processing_application_id IS NOT NULL)) AS processingCard,
                (SELECT a.status FROM design_processing_application a WHERE a.package_id=p.id AND a.order_id=p.order_id
                    AND a.is_deleted=0) AS applicationStatus,
                (EXISTS(SELECT 1 FROM design_product d WHERE d.package_id=p.id AND d.order_id=p.order_id AND d.is_deleted=0)
                 OR EXISTS(SELECT 1 FROM design_instruction d WHERE d.package_id=p.id AND d.order_id=p.order_id AND d.is_deleted=0)
                 OR EXISTS(SELECT 1 FROM design_drawing d WHERE d.package_id=p.id AND d.order_id=p.order_id AND d.is_deleted=0)) AS medicalDocs
                FROM design_package p WHERE p.is_deleted=0 AND
            """;

    @Select("SELECT branch FROM (" + ASSOCIATIONS
            + " p.order_id=#{orderId} AND p.id=#{packageId}) facts) associated")
    Integer selectAssociatedType(@Param("orderId") Long orderId,
                                 @Param("packageId") Long packageId);

    @Select("<script>" + ASSOCIATIONS + " p.id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>) facts</script>")
    List<Association> selectAssociations(@Param("ids") Collection<Long> ids);

    /** 原包及属于本订单有效批次的追加包。取消或删除批次中的包不占用可上传路线。 */
    static LambdaQueryWrapper<DesignPackageEntity> activePackages() {
        return new LambdaQueryWrapper<DesignPackageEntity>().and(scope -> scope.isNull(DesignPackageEntity::getBatchId)
                .or().exists("SELECT 1 FROM design_package_batch b WHERE b.id=design_package.batch_id "
                        + "AND b.order_id=design_package.order_id AND b.is_deleted=0 AND b.status<>'CANCELLED'"));
    }
}
