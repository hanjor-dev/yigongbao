package com.yigongbao.module.backup.identity;

import com.yigongbao.module.backup.identity.model.AccountSyncPage;
import com.yigongbao.module.backup.identity.mapper.BackupAccountMapper;
import com.yigongbao.module.system.user.entity.UserEntity;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AccountSyncServiceImplTest {
    @Test
    void returnsStableIncrementalCursorAndDoesNotLogPassword() {
        BackupAccountMapper mapper = mock(BackupAccountMapper.class);
        UserEntity first = user(1L, LocalDateTime.of(2026, 1, 1, 0, 0));
        UserEntity second = user(2L, LocalDateTime.of(2026, 1, 2, 0, 0));
        when(mapper.selectIncremental(any(), any(), eq(2))).thenReturn(List.of(first, second));

        AccountSyncPage page = new AccountSyncServiceImpl(mapper)
                .listIncremental(null, 1);

        assertThat(page.items()).hasSize(1);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor().id()).isEqualTo(1L);
        assertThat(page.nextCursor().updateTime()).isEqualTo(
                LocalDateTime.of(2026, 1, 1, 0, 0)
                        .atZone(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC).toOffsetDateTime());
        assertThat(page.items().get(0).passwordHash()).isEqualTo("$2a$10$stored-hash");
    }

    @Test
    void includesLogicalDeletionAsDisabledAccountEvent() {
        BackupAccountMapper mapper = mock(BackupAccountMapper.class);
        UserEntity deleted = user(9L, LocalDateTime.of(2026, 1, 3, 0, 0));
        deleted.setIsDeleted(1);
        when(mapper.selectIncremental(any(), any(), eq(201))).thenReturn(List.of(deleted));

        AccountSyncPage page = new AccountSyncServiceImpl(mapper).listIncremental(null, 200);

        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.deleted()).isTrue();
            assertThat(item.status()).isZero();
        });
    }

    private static UserEntity user(Long id, LocalDateTime updateTime) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setUsername("u" + id);
        user.setPassword("$2a$10$stored-hash");
        user.setStatus(1);
        user.setUpdateTime(updateTime);
        user.setCreateTime(updateTime);
        return user;
    }
}
