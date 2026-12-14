package com.yigongbao.module.notification.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yigongbao.common.enums.DataScopeTypeEnum;
import com.yigongbao.common.util.OrderDisplayCodes;
import com.yigongbao.module.notification.dto.MessageQueryDTO;
import com.yigongbao.module.notification.dto.NotificationContext;
import com.yigongbao.module.notification.dto.NotificationDTO;
import com.yigongbao.module.notification.entity.NotificationMessageEntity;
import com.yigongbao.module.notification.enums.BizStatusEnum;
import com.yigongbao.module.notification.mapper.NotificationMessageMapper;
import com.yigongbao.module.notification.mapper.UserQueryMapper;
import com.yigongbao.module.notification.service.INotificationService;
import com.yigongbao.module.notification.vo.MessageVO;
import com.yigongbao.module.notification.vo.UnreadCountVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 通知服务实现
 * 三个 send 重载最终都收束到 send(List, dto)，统一完成持久化和 WebSocket 推送
 *
 * @author hanjor
 * @date 2026-06-18
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class NotificationServiceImpl extends ServiceImpl<NotificationMessageMapper, NotificationMessageEntity>
        implements INotificationService {

    private final UserQueryMapper userQueryMapper;
    private final NotificationPushService pushService;
    private final NotificationMessageMapper notificationMessageMapper;

    /**
     * 按角色+数据权限范围发送通知
     * 先解析目标用户列表，再委托给 send(List, dto)
     */
    @Override
    public void send(String roleCode, NotificationContext context, NotificationDTO dto) {
        List<Long> userIds = resolveUserIds(roleCode, context);
        if (!userIds.isEmpty()) {
            send(userIds, dto);
        }
    }

    /**
     * 解析角色+数据权限范围对应的用户ID列表
     *
     * 【通知范围与数据权限无关】
     * - context 为空时：查询该角色的全部用户
     * - context 提供范围时：根据角色权限类型匹配对应的查询方法
     */
    @Override
    public List<Long> resolveUserIds(String roleCode, NotificationContext context) {
        String scopeType = userQueryMapper.findDataScopeTypeByRoleCode(roleCode);
        DataScopeTypeEnum scope = DataScopeTypeEnum.getByCodeOrDefault(scopeType);

        // 无范围限制：查询该角色全部用户
        if (isEmptyContext(context)) {
            return userQueryMapper.findUserIdsByRoleAll(roleCode);
        }

        return switch (scope) {
            case ALL -> {
                // ALL权限：优先使用context提供的范围，无范围时查询全部
                if (context.getOrgId() != null) {
                    yield userQueryMapper.findUserIdsByRoleAndOrg(roleCode, context.getOrgId());
                } else if (context.getCenterId() != null) {
                    yield userQueryMapper.findUserIdsByRoleAndCenter(roleCode, context.getCenterId());
                } else if (context.getDeptId() != null) {
                    yield userQueryMapper.findUserIdsByRoleAndDept(roleCode, context.getDeptId());
                } else {
                    yield userQueryMapper.findUserIdsByRoleAll(roleCode);
                }
            }
            case ORG -> {
                if (context.getOrgId() == null) {
                    log.warn("ORG scope 缺少 orgId: roleCode={}", roleCode);
                    yield Collections.emptyList();
                }
                yield userQueryMapper.findUserIdsByRoleAndOrg(roleCode, context.getOrgId());
            }
            case DEPT -> {
                if (context.getDeptId() != null) {
                    yield userQueryMapper.findUserIdsByRoleAndDept(roleCode, context.getDeptId());
                } else if (context.getOrgId() != null) {
                    yield userQueryMapper.findUserIdsByRoleAndOrg(roleCode, context.getOrgId());
                } else {
                    log.warn("DEPT scope 缺少 deptId/orgId: roleCode={}", roleCode);
                    yield Collections.emptyList();
                }
            }
            case CENTER -> {
                if (context.getCenterId() == null) {
                    log.warn("CENTER scope 缺少 centerId: roleCode={}", roleCode);
                    yield Collections.emptyList();
                }
                yield userQueryMapper.findUserIdsByRoleAndCenter(roleCode, context.getCenterId());
            }
            case HOSPITALS -> {
                if (context.getHospitalId() == null) {
                    log.warn("HOSPITALS scope 缺少 hospitalId: roleCode={}", roleCode);
                    yield Collections.emptyList();
                }
                yield userQueryMapper.findUserIdsByRoleAndHospital(roleCode, context.getHospitalId());
            }
            default -> {
                log.warn("SELF scope 不适用角色推送，请改用 send(userId, dto): roleCode={}", roleCode);
                yield Collections.emptyList();
            }
        };
    }

    /**
     * 判断 context 是否为空（无范围限制）
     */
    private boolean isEmptyContext(NotificationContext context) {
        return context.getOrgId() == null
            && context.getHospitalId() == null
            && context.getDeptId() == null
            && context.getCenterId() == null;
    }

    /**
     * 发送给单个用户，包装后委托给 send(List, dto)
     */
    @Override
    public void send(Long userId, NotificationDTO dto) {
        send(Collections.singletonList(userId), dto);
    }

    /**
     * 最终收束点：批量持久化消息记录，再推送 WebSocket
     * 推送失败不影响消息持久化
     */
    @Override
    @Transactional(rollbackFor = Exception.class, propagation = org.springframework.transaction.annotation.Propagation.REQUIRED)
    public void send(List<Long> userIds, NotificationDTO dto) {
        if (CollectionUtils.isEmpty(userIds)) {
            return;
        }
        if (dto.getTitle() == null || dto.getTitle().isBlank()) {
            log.error("通知 title 为空，跳过发送: category={}, bizId={}", dto.getCategory(), dto.getBizId());
            return;
        }
        // 为每个接收人创建一条独立消息记录
        List<NotificationMessageEntity> entities = userIds.stream()
                .map(uid -> buildEntity(uid, dto))
                .collect(Collectors.toList());
        projectOrderMessages(entities);
        saveBatch(entities);

        // 事务提交后推送（异步执行，失败不影响消息保存）
        try {
            pushService.pushToUsers(userIds, entities);
            log.info("通知发送完成: title={}, category={}, type={}, bizType={}, bizId={}, receiverCount={}, receiverIds={}",
                    dto.getTitle(), dto.getCategory(), dto.getMessageType(),
                    dto.getBizType(), dto.getBizId(), userIds.size(), userIds);
        } catch (Exception e) {
            log.error("WebSocket推送失败（消息已保存）: title={}, receiverCount={}", dto.getTitle(), userIds.size(), e);
        }
    }

    /**
     * 分页查询消息列表，按创建时间倒序
     */
    @Override
    public IPage<MessageVO> listMessages(MessageQueryDTO query, Long receiverId) {
        LambdaQueryWrapper<NotificationMessageEntity> wrapper = new LambdaQueryWrapper<NotificationMessageEntity>()
                .eq(NotificationMessageEntity::getReceiverId, receiverId)
                .eq(query.getCategory() != null, NotificationMessageEntity::getCategory, query.getCategory())
                .eq(query.getIsRead() != null, NotificationMessageEntity::getIsRead, query.getIsRead())
                .eq(query.getIsConfirmed() != null, NotificationMessageEntity::getIsConfirmed, query.getIsConfirmed())
                .eq(query.getMessageType() != null, NotificationMessageEntity::getMessageType, query.getMessageType())
                .orderByDesc(NotificationMessageEntity::getCreateTime);
        IPage<NotificationMessageEntity> messages = page(new Page<>(query.getPageNum(), query.getPageSize()), wrapper);
        projectOrderMessages(messages.getRecords());
        return messages.convert(this::toVO);
    }

    /**
     * 获取未读数（总数 + 按分类）
     */
    @Override
    public UnreadCountVO getUnreadCount(Long receiverId) {
        List<Map<String, Object>> rows = baseMapper.selectUnreadCountByCategory(receiverId);
        // 聚合各分类未读数，并计算总数
        Map<String, Long> byCategory = rows.stream().collect(Collectors.toMap(
                r -> (String) r.get("category"),
                r -> ((Number) r.get("count")).longValue(),
                Long::sum,
                LinkedHashMap::new
        ));
        UnreadCountVO vo = new UnreadCountVO();
        vo.setTotal(byCategory.values().stream().mapToLong(Long::longValue).sum());
        vo.setByCategory(byCategory);
        return vo;
    }

    /**
     * 标记单条消息为已读
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markRead(Long id, Long receiverId) {
        baseMapper.batchMarkRead(Collections.singletonList(id), receiverId);
        log.info("标记消息已读: messageId={}, receiverId={}", id, receiverId);
    }

    /**
     * 批量/全部标记已读
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void batchMarkRead(List<Long> ids, String category, Boolean markAll, Long receiverId) {
        if (Boolean.TRUE.equals(markAll)) {
            // markAll=true 时，按分类（或全部）批量标记
            baseMapper.markAllRead(receiverId, category);
            log.info("批量标记全部已读: receiverId={}, category={}", receiverId, category);
        } else if (CollectionUtils.isEmpty(ids)) {
            log.warn("批量标记已读参数异常: ids 为空且 markAll=false, receiverId={}", receiverId);
            return;
        } else {
            baseMapper.batchMarkRead(ids, receiverId);
            log.info("批量标记已读: receiverId={}, messageIds={}", receiverId, ids);
        }
    }

    /**
     * 确认弹窗消息，同时标记已读
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirm(Long id, Long receiverId) {
        update(new LambdaUpdateWrapper<NotificationMessageEntity>()
                .eq(NotificationMessageEntity::getId, id)
                .eq(NotificationMessageEntity::getReceiverId, receiverId)
                .set(NotificationMessageEntity::getIsConfirmed, 1)
                .set(NotificationMessageEntity::getConfirmedTime, LocalDateTime.now())
                .set(NotificationMessageEntity::getIsRead, 1)
                .set(NotificationMessageEntity::getReadTime, LocalDateTime.now()));
        log.info("弹窗消息已确认: messageId={}, receiverId={}", id, receiverId);
    }

    /**
     * 逻辑删除消息
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteMessage(Long id, Long receiverId) {
        remove(new LambdaQueryWrapper<NotificationMessageEntity>()
                .eq(NotificationMessageEntity::getId, id)
                .eq(NotificationMessageEntity::getReceiverId, receiverId));
        log.info("消息已删除: messageId={}, receiverId={}", id, receiverId);
    }

    @Override
    @org.springframework.scheduling.annotation.Async
    public void pushPendingNotifications(Long userId) {
        List<NotificationMessageEntity> pending = list(new LambdaQueryWrapper<NotificationMessageEntity>()
                .eq(NotificationMessageEntity::getReceiverId, userId)
                .eq(NotificationMessageEntity::getMessageType, "POPUP")
                .eq(NotificationMessageEntity::getBizStatus, BizStatusEnum.PENDING.getCode())
                .eq(NotificationMessageEntity::getIsConfirmed, 0)
                .eq(NotificationMessageEntity::getIsDeleted, 0));
        if (!pending.isEmpty()) {
            projectOrderMessages(pending);
            pending.forEach(msg -> pushService.pushToUser(userId, msg));
            log.info("补推离线通知: userId={}, count={}", userId, pending.size());
        }
    }

    @Override
    public void updateRemark(String bizType, Long bizId, String category, String remark) {
        notificationMessageMapper.updateRemark(bizType, bizId, category, remark);
    }

    /**
     * 构建消息实体
     * 枚举字段（messageType/category）需单独转换为 code，其余字段通过 copyProperties 批量复制
     */
    private NotificationMessageEntity buildEntity(Long userId, NotificationDTO dto) {
        NotificationMessageEntity entity = new NotificationMessageEntity();
        BeanUtils.copyProperties(dto, entity, "messageType", "category");
        entity.setReceiverId(userId);
        entity.setMessageType(dto.getMessageType() != null ? dto.getMessageType().getCode() : null);
        entity.setCategory(dto.getCategory() != null ? dto.getCategory().getCode() : null);
        entity.setBizType(dto.getBizType());
        entity.setIsRead(0);
        entity.setIsConfirmed(0);
        entity.setBizStatus(BizStatusEnum.PENDING.getCode());
        return entity;
    }

    private static final Set<String> ORDER_TYPES = Set.of("ORDER", "MODIFY_APPLY", "CANCEL_APPLY", "PRODUCTION_CARD");
    private static final ObjectMapper JSON = new ObjectMapper();

    private void projectOrderMessages(List<NotificationMessageEntity> messages) {
        var groups = messages.stream()
                .filter(message -> message.getBizType() != null && ORDER_TYPES.contains(message.getBizType()))
                .collect(Collectors.groupingBy(NotificationMessageEntity::getBizType));
        groups.forEach((type, group) -> {
            Set<Long> ids = group.stream().map(NotificationMessageEntity::getBizId)
                    .filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, NotificationMessageMapper.OrderReference> refs = new HashMap<>();
            if (!ids.isEmpty()) notificationMessageMapper.findOrderReferences(type, ids)
                    .forEach(ref -> refs.put(ref.bizId(), ref));
            for (NotificationMessageEntity message : group) {
                var ref = refs.get(message.getBizId());
                message.setContent(displayContent(message.getContent(), ref));
                if (ref != null) {
                    if (message.getTitle() != null) message.setTitle(displayText(message.getTitle(), ref));
                    if (message.getBizData() != null) message.setBizData(displayBizData(message.getBizData(), ref));
                } else {
                    message.setBizData(null);
                }
            }
        });
    }

    private static String displayBizData(String data, NotificationMessageMapper.OrderReference reference) {
        try {
            if (!(JSON.readTree(data) instanceof com.fasterxml.jackson.databind.node.ObjectNode object)) return null;
            boolean hasOrder = object.remove("publicOrderCode") != null;
            if (hasOrder || object.has("orderCode")) object.put("orderCode", reference.publicCode());
            if (object.has("orderNo")) object.put("orderNo", reference.publicCode());
            return object.toString();
        } catch (JsonProcessingException malformed) {
            return null;
        }
    }

    static String displayContent(String content, NotificationMessageMapper.OrderReference reference) {
        try {
            var body = JSON.readTree(content);
            if (body == null || !body.path("fields").isArray() || reference == null) return "{\"fields\":[]}";
            var result = JSON.createObjectNode();
            var fields = result.putArray("fields");
            boolean hasOrder = false;
            for (var field : body.get("fields")) {
                String key = field.path("key").asText();
                if ("publicOrderCode".equals(key) || "orderCode".equals(key)) {
                    if (!hasOrder) fields.addObject().put("key", "orderCode").put("label", "订单号")
                            .put("value", Objects.toString(reference.publicCode(), ""));
                    hasOrder = true;
                } else if (field.isObject()) {
                    fields.addObject().put("key", key).put("label", field.path("label").asText())
                            .put("value", displayText(field.path("value").asText(), reference));
                }
            }
            result.put("remark", displayText(body.path("remark").asText(""), reference));
            return result.toString();
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return "{\"fields\":[]}";
        }
    }

    private static String displayText(String text, NotificationMessageMapper.OrderReference ref) {
        return OrderDisplayCodes.fileName(text, ref.realCode(), ref.publicCode());
    }

    private MessageVO toVO(NotificationMessageEntity e) {
        MessageVO vo = new MessageVO();
        BeanUtils.copyProperties(e, vo);
        return vo;
    }
}
