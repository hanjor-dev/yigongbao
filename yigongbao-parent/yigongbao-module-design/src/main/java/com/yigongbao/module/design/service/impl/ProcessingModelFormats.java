package com.yigongbao.module.design.service.impl;

import com.yigongbao.common.enums.SystemConfigKeyEnum;
import com.yigongbao.common.config.DefaultConfigProperties;
import com.yigongbao.module.system.config.service.ConfigService;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ProcessingModelFormats {
    private final ConfigService config;

    static Set<String> allowedExtensions(ConfigService config) {
        String allowed = config.getConfigValue(SystemConfigKeyEnum.DESIGN_PACKAGE_ALLOWED_EXTENSIONS.getKey());
        return parse(allowed == null || allowed.isBlank() ? DefaultConfigProperties.DEFAULT_PACKAGE_EXTENSIONS : allowed);
    }

    Set<String> auxiliaryExtensions() {
        // 已入包的文件在上传时已通过站点白名单，之后收紧上传格式不能漏掉旧包里的模型。
        String auxiliary = config.getConfigValue(SystemConfigKeyEnum.DESIGN_PACKAGE_AUXILIARY_EXTENSIONS.getKey());
        return parse(auxiliary == null ? DefaultConfigProperties.DEFAULT_PACKAGE_AUXILIARY_EXTENSIONS : auxiliary);
    }

    private static Set<String> parse(String value) {
        return Arrays.stream(value.split(",")).map(String::trim).filter(ext -> !ext.isEmpty())
                .map(ProcessingModelFormats::withDot).collect(Collectors.toSet());
    }

    static String withDot(String value) {
        String ext = value.strip().toLowerCase(Locale.ROOT);
        return ext.startsWith(".") ? ext : "." + ext;
    }
}
