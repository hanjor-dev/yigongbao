package com.yigongbao.framework.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 普通用户登录认证与内部机器接口的路径隔离契约。 */
class SaTokenConfigTest {

    @Test
    void excludesMachineAuthenticatedInternalApisFromUserLoginAuthentication() {
        assertThat(SaTokenConfig.machineInternalPattern()).isEqualTo("/internal/**");
    }
}
