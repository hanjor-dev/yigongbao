package com.yigongbao.module.backup.identity.model;

import java.util.List;

public record AccountSyncPage(List<AccountSyncRecord> items, AccountSyncCursor nextCursor,
                              boolean hasMore, AccountSyncCursor highWatermark) {
    public AccountSyncPage(List<AccountSyncRecord> items, AccountSyncCursor nextCursor, boolean hasMore) {
        this(items, nextCursor, hasMore, null);
    }
    public AccountSyncPage {
        items = List.copyOf(items == null ? List.of() : items);
    }
}
