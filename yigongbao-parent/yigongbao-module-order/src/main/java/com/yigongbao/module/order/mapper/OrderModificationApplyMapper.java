package com.yigongbao.module.order.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yigongbao.module.order.entity.OrderModificationApplyEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 订单修改申请 Mapper
 *
 * @author hanjor
 * @date 2026-06-08
 */
@Mapper
public interface OrderModificationApplyMapper extends BaseMapper<OrderModificationApplyEntity> {

    String VALID_DIFF = "IF(JSON_VALID(a.modification_diff), a.modification_diff, '{}')";
    String ACTIVE_CANCELLATION_AT = """
            FROM order_modification_apply a JOIN order_main o ON o.id = a.order_id
            WHERE a.is_deleted = 0 AND o.is_deleted = 0 AND a.status = 1
              AND a.apply_phase = 20 AND o.phase = 20
              AND JSON_TYPE(JSON_EXTRACT(
            """ + VALID_DIFF + ", '$.printCancellation.submitted')) = 'OBJECT' AND a.expire_time > ";
    String ACTIVE_CANCELLATION = ACTIVE_CANCELLATION_AT + "CURRENT_TIMESTAMP(6) ";
    String PROTECTED_IDS = "JSON_EXTRACT(" + VALID_DIFF + ", '$.printCancellation.executed.protectedPackageIds')";

    @Select("SELECT * FROM order_modification_apply WHERE id = #{id} AND is_deleted = 0 FOR UPDATE")
    OrderModificationApplyEntity selectByIdForUpdate(@Param("id") Long id);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM order_modification_apply
            WHERE order_id = #{orderId} AND status = 1 AND is_deleted = 0
              AND expire_time > CURRENT_TIMESTAMP(6) AND (apply_phase IS NULL OR apply_phase = #{phase})
            FOR UPDATE)
            """)
    boolean hasPendingForUpdate(@Param("orderId") Long orderId, @Param("phase") Integer phase);

    @Select("SELECT EXISTS (SELECT 1 " + ACTIVE_CANCELLATION + "AND a.order_id = #{orderId} FOR UPDATE)")
    boolean hasActivePrintCancellation(@Param("orderId") Long orderId);

    /** 详情取卡和到期比较共用同一时点及快照，避免在两条查询间跨过到期边界。 */
    @Select("SELECT EXISTS (SELECT 1 " + ACTIVE_CANCELLATION_AT + "#{readTime} AND a.order_id=#{orderId})")
    boolean hasActivePrintCancellationAt(@Param("orderId") Long orderId, @Param("readTime") LocalDateTime readTime);

    /** 仅审批事务抢占成功至写入执行结果期间，才能进入取消本地打印的回写分支。 */
    @Select("""
            SELECT EXISTS (SELECT 1 FROM order_modification_apply a
            WHERE a.id = #{applyId} AND a.order_id = #{orderId} AND a.is_deleted = 0
              AND a.status = 2 AND a.audit_time IS NULL AND a.apply_phase = 20
              AND JSON_EXTRACT(IF(JSON_VALID(a.modification_content), a.modification_content, '{}'),
                               '$.needsPhysicalDelivery') = 0
              AND JSON_TYPE(JSON_EXTRACT(
            """ + VALID_DIFF + ", '$.printCancellation.submitted')) = 'OBJECT' AND JSON_EXTRACT("
            + VALID_DIFF + ", '$.printCancellation.executed') IS NULL FOR UPDATE)")
    boolean hasClaimedPrintCancellation(@Param("orderId") Long orderId, @Param("applyId") Long applyId);

    @Select("<script> SELECT DISTINCT a.order_id " + ACTIVE_CANCELLATION + """
            AND <choose><when test="orderIds != null and !orderIds.isEmpty()">a.order_id IN
            <foreach collection="orderIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </when><otherwise>1 = 0</otherwise></choose></script>
            """)
    List<Long> activePrintCancellationOrderIds(@Param("orderIds") Collection<Long> orderIds);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM order_modification_apply a
            WHERE a.order_id = #{orderId} AND a.status = 2 AND a.is_deleted = 0
              AND JSON_CONTAINS(
            """ + PROTECTED_IDS + ", JSON_QUOTE(CAST(#{packageId} AS CHAR))) FOR SHARE)")
    boolean isProtectedPrintPackage(@Param("orderId") Long orderId, @Param("packageId") Long packageId);

    @Select("<script> SELECT DISTINCT p.id FROM order_modification_apply a JOIN JSON_TABLE("
            + VALID_DIFF + """
            , '$.printCancellation.executed.protectedPackageIds[*]' COLUMNS (id BIGINT PATH '$')) p ON TRUE
            WHERE a.status = 2 AND a.is_deleted = 0
            AND <choose><when test="orderIds != null and !orderIds.isEmpty()">a.order_id IN
            <foreach collection="orderIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </when><otherwise>1 = 0</otherwise></choose></script>
            """)
    List<Long> protectedPrintPackageIdsForOrders(@Param("orderIds") Collection<Long> orderIds);

    /**
     * 将指定订单中已到期或订单阶段已变化的待审核申请实时标记为过期。
     */
    @Update("""
        UPDATE order_modification_apply a
        INNER JOIN order_main o ON o.id = a.order_id AND o.is_deleted = 0
        SET a.status = 4
        WHERE a.order_id = #{orderId}
          AND a.status = 1
          AND a.is_deleted = 0
          AND (a.expire_time IS NULL OR a.expire_time <= #{now}
               OR (a.apply_phase IS NOT NULL AND a.apply_phase <> o.phase))
    """)
    int expireApplicationsForOrder(@Param("orderId") Long orderId,
                                    @Param("now") LocalDateTime now);

    @Update("""
        UPDATE order_modification_apply a
        INNER JOIN order_main o ON o.id = a.order_id AND o.is_deleted = 0
        SET a.status = 4
        WHERE a.status = 1
          AND a.is_deleted = 0
          AND a.apply_phase IS NOT NULL
          AND a.apply_phase <> o.phase
    """)
    int expireApplicationsForChangedPhase();
}
