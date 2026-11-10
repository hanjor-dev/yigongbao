package com.yigongbao.module.backup.identity;

import com.yigongbao.module.backup.identity.model.AccountSyncCursor;
import com.yigongbao.module.backup.identity.model.AccountSyncPage;

public interface AccountSyncService {
    default AccountSyncPage listIncremental(AccountSyncCursor cursor, int pageSize) {
        return listIncremental(cursor, null, pageSize);
    }
    AccountSyncPage listIncremental(AccountSyncCursor cursor, AccountSyncCursor highWatermark, int pageSize);
}
