package com.yigongbao.module.backup.receipt;

import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.receipt.controller.ReceiptController;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 回执状态冲突属于可识别业务冲突，不得伪装成 HTTP 500。 */
class ReceiptControllerConflictTest {
    @Test
    void mapsReceiptVersionConflictToStableHttp409Response() {
        ReceiptController controller = new ReceiptController(mock(ReceiptService.class));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("backup.security.requestId", "req-42");

        var response = controller.handleConflict(
                new ReceiptConflictException(BackupErrorCode.STATE_CONFLICT, "凭证版本必须大于当前凭证版本"),
                request);

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("STATE_CONFLICT");
        assertThat(response.getBody().requestId()).isEqualTo("req-42");
    }
}
