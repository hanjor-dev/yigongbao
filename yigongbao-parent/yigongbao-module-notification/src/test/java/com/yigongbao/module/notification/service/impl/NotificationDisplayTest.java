package com.yigongbao.module.notification.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.springframework.beans.BeanUtils;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import com.yigongbao.module.notification.dto.MessageQueryDTO;
import com.yigongbao.module.notification.entity.NotificationMessageEntity;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.Set;
import java.util.List;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.module.notification.mapper.NotificationMessageMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class NotificationDisplayTest {
    @Test void approvalRemarkAndCardFieldsPreserveLongerBatchNumbers() throws Exception {
        var order = new NotificationMessageMapper.OrderReference(12L, "20261201000001", "PUBLIC");
        String content = """
                {"fields":[{"key":"auditReason","value":"批次2026120100000199，订单20261201000001"}],
                 "remark":"批次9920261201000001；订单20261201000001"}
                """;
        var projected = new ObjectMapper().readTree(NotificationServiceImpl.displayContent(content, order));
        assertThat(projected.at("/fields/0/value").asText()).isEqualTo("批次2026120100000199，订单PUBLIC");
        assertThat(projected.path("remark").asText()).isEqualTo("批次9920261201000001；订单PUBLIC");
    }

    @Test void historicalCardUsesOneOrderNumberAndPreservesOtherFields() throws Exception {
        var order = new NotificationMessageMapper.OrderReference(12L, "20261201000001", "VIRTUAL");
        String input = """
                {"fields":[{"key":"orderCode","label":"订单号","value":"20261201000001"},
                           {"key":"publicOrderCode","label":"虚拟单号","value":"VIRTUAL"},
                           {"key":"patientName","label":"患者","value":"测试"}],"remark":"查20261201000001"}
                """;
        String projected = NotificationServiceImpl.displayContent(input, order);
        assertThat(projected).doesNotContain("20261201000001", "虚拟单号");
        var body = new ObjectMapper().readTree(projected);
        assertThat(body.get("fields").size()).isEqualTo(2);
        assertThat(body.at("/fields/0/value").asText()).isEqualTo("VIRTUAL");
        assertThat(body.at("/remark").asText()).isEqualTo("查VIRTUAL");
        assertThat(NotificationServiceImpl.displayContent("invalid20261201000001", order))
                .doesNotContain("20261201000001");
    }
    @Test void listAndReconnectUseTheSameCardWithoutUpdatingHistory() {
        var mapper = Mockito.mock(NotificationMessageMapper.class);
        var push = Mockito.mock(NotificationPushService.class);
        var service = Mockito.spy(new NotificationServiceImpl(null, push, mapper));
        var original = new NotificationMessageEntity();
        original.setId(43L);
        original.setBizType("CANCEL_APPLY");
        original.setBizId(12L);
        original.setReceiverId(9L);
        original.setContent("""
                {"fields":[{"key":"orderCode","label":"订单号","value":"REAL"}]}
                """);
        var pending = new NotificationMessageEntity();
        BeanUtils.copyProperties(original, pending);
        var page = new Page<NotificationMessageEntity>();
        page.setRecords(List.of(original));
        Mockito.doReturn(page).when(service).page(ArgumentMatchers.any(),
                ArgumentMatchers.any());
        Mockito.doReturn(List.of(pending)).when(service).list(
                ArgumentMatchers.any(Wrapper.class));
        Mockito.when(mapper.findOrderReferences("CANCEL_APPLY", Set.of(12L)))
                .thenReturn(List.of(new NotificationMessageMapper.OrderReference(12L, "REAL", "PUBLIC")));
        var query = new MessageQueryDTO();
        query.setPageNum(1);
        query.setPageSize(10);
        var card = service.listMessages(query, 9L).getRecords().get(0);
        service.pushPendingNotifications(9L);
        Mockito.verify(push).pushToUser(9L, pending);
        assertThat(card.getContent()).contains("PUBLIC").doesNotContain("REAL");
        assertThat(pending.getContent()).isEqualTo(card.getContent());
        assertThat(card.getId()).isEqualTo(43L);
        Mockito.verify(mapper, Mockito.times(2))
                .findOrderReferences("CANCEL_APPLY", Set.of(12L));
        Mockito.verifyNoMoreInteractions(mapper);
    }

    @Test void newCardIsProjectedBeforeSaveAndRealtimePush() {
        var mapper = Mockito.mock(NotificationMessageMapper.class);
        var push = Mockito.mock(NotificationPushService.class);
        var service = Mockito.spy(new NotificationServiceImpl(null, push, mapper));
        Mockito.when(mapper.findOrderReferences("ORDER", Set.of(8L))).thenReturn(
                List.of(new NotificationMessageMapper.OrderReference(8L, "12345678", "PUBLIC")));
        Mockito.doReturn(true).when(service).saveBatch(ArgumentMatchers.anyCollection());
        var dto = com.yigongbao.module.notification.dto.NotificationDTO.builder()
                .bizType("ORDER").bizId(8L).title("订单待处理")
                .content("{\"fields\":[{\"key\":\"orderCode\",\"value\":\"12345678\"}]}")
                .bizData("{\"orderId\":12345678}").build();
        service.send(List.of(9L), dto);
        var captor = org.mockito.ArgumentCaptor.<List<NotificationMessageEntity>>captor();
        Mockito.verify(push).pushToUsers(ArgumentMatchers.eq(List.of(9L)), captor.capture());
        var messages = captor.getValue();
        Mockito.verify(service).saveBatch(messages);
        assertThat(messages.get(0).getContent()).contains("PUBLIC").doesNotContain("12345678");
        assertThat(messages.get(0).getBizData()).isEqualTo("{\"orderId\":12345678}");
    }

}
