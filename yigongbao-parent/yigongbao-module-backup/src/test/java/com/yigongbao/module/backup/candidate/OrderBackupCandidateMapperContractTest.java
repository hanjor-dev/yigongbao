package com.yigongbao.module.backup.candidate;

import com.yigongbao.module.backup.candidate.mapper.OrderBackupCandidateMapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** 候选查询必须只返回尚未形成有效备份凭证的活动订单。 */
class OrderBackupCandidateMapperContractTest {
    @Test
    void searchExcludesTerminalEventsAndOrdersAlreadyBackedUp() throws Exception {
        Method search = Arrays.stream(OrderBackupCandidateMapper.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("search"))
                .findFirst().orElseThrow();
        String sql = String.join(" ", search.getAnnotation(Select.class).value()).toLowerCase();

        assertThat(sql).contains("event_status = 'active'", "not exists", "order_backup_receipt",
                "receipt.is_current = 1", "receipt.receipt_status = 'active'",
                "order_created_at < #{ordercreatedbefore}");
        assertThat(sql).doesNotContain("backup_completeness");
    }
}
