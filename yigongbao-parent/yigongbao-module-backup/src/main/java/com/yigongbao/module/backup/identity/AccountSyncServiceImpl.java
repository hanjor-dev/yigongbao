package com.yigongbao.module.backup.identity;

import com.yigongbao.module.backup.identity.mapper.BackupAccountMapper;
import com.yigongbao.module.backup.identity.model.AccountSyncCursor;
import com.yigongbao.module.backup.identity.model.AccountSyncPage;
import com.yigongbao.module.backup.identity.model.AccountSyncRecord;
import com.yigongbao.module.system.user.entity.UserEntity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

/** 线上账号增量同步；仅返回本地认证所需字段，不输出密码哈希日志。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccountSyncServiceImpl implements AccountSyncService {
    private final BackupAccountMapper accountMapper;

    @Override
    public AccountSyncPage listIncremental(AccountSyncCursor cursor, AccountSyncCursor requestedHighWatermark, int pageSize) {
        int safeSize = Math.max(1, Math.min(pageSize, 500));
        AccountSyncCursor highWatermark = requestedHighWatermark;
        if (highWatermark == null) {
            UserEntity last = accountMapper.selectHighWatermark();
            if (last != null) highWatermark = cursorOf(last);
        }
        LocalDateTime updateTime = cursor == null || cursor.updateTime() == null ? null
                : cursor.updateTime().atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        Long afterId = cursor == null ? null : cursor.id();
        LocalDateTime upperTime = highWatermark == null || highWatermark.updateTime() == null ? null
                : highWatermark.updateTime().atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        Long upperId = highWatermark == null ? null : highWatermark.id();
        List<UserEntity> rows = accountMapper.selectIncremental(updateTime, afterId, upperTime, upperId, safeSize + 1);
        boolean hasMore = rows.size() > safeSize;
        List<UserEntity> pageRows = hasMore ? rows.subList(0, safeSize) : rows;
        List<AccountSyncRecord> records = pageRows.stream().map(this::toRecord).toList();
        AccountSyncCursor next = records.isEmpty() ? cursor : new AccountSyncCursor(
                records.get(records.size() - 1).updateTime(), records.get(records.size() - 1).id());
        log.info("备份账号增量同步完成: count={}, hasMore={}", records.size(), hasMore);
        return new AccountSyncPage(records, next, hasMore, highWatermark);
    }

    private AccountSyncCursor cursorOf(UserEntity user) {
        LocalDateTime time = user.getUpdateTime() == null ? user.getCreateTime() : user.getUpdateTime();
        return new AccountSyncCursor(time.atZone(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC).toOffsetDateTime(), user.getId());
    }

    private AccountSyncRecord toRecord(UserEntity user) {
        LocalDateTime updateTime = user.getUpdateTime() == null ? user.getCreateTime() : user.getUpdateTime();
        boolean deleted = Integer.valueOf(1).equals(user.getIsDeleted());
        int status = deleted || user.getStatus() == null ? 0 : user.getStatus();
        return new AccountSyncRecord(user.getId(), user.getUsername(), user.getPassword(), status,
                user.getRealName(), user.getPhone(), user.getEmail(), user.getRoleCode(),
                updateTime.atZone(ZoneId.systemDefault()).withZoneSameInstant(ZoneOffset.UTC).toOffsetDateTime(), deleted);
    }
}
