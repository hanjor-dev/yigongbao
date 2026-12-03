package com.yigongbao.module.production.record.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.module.design.dto.SaveDesignColumnConfigDTO;
import com.yigongbao.module.design.helper.DesignQueryHelper;
import com.yigongbao.module.design.service.impl.DesignWorkorderServiceImpl;
import com.yigongbao.module.order.helper.OrderQueryHelper;
import com.yigongbao.module.order.service.impl.OrderMainServiceImpl;
import com.yigongbao.module.order.vo.order.OrderColumnConfigVO;
import com.yigongbao.module.production.qc.dto.SaveQcColumnConfigDTO;
import com.yigongbao.module.production.qc.service.impl.ProductionQcServiceImpl;
import com.yigongbao.module.production.record.dto.SaveProductionColumnConfigDTO;
import com.yigongbao.module.production.warehouse.dto.SaveWarehouseColumnConfigDTO;
import com.yigongbao.module.production.warehouse.service.impl.WarehouseServiceImpl;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.service.UserService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderColumnPreferencesTest {
    private final ObjectMapper json = new ObjectMapper();
    private final UserService users = mock(UserService.class);
    private final ConfigService defaults = mock(ConfigService.class);

    @ParameterizedTest
    @CsvSource({"order,orderCode,订单编号", "design,orderCode,订单编号", "production,orderCode,订单流水号",
            "quality,orderCode,订单号", "warehouse,orderNo,订单号"})
    void defaultsLegacyUpgradeAndPersonalRoundTrip(String module, String key, String label) throws Exception {
        Object service;
        Class<?> request;
        switch (module) {
            case "order" -> {
                service = fixture(OrderMainServiceImpl.class);
                ReflectionTestUtils.setField(service, "orderQueryHelper", fixture(OrderQueryHelper.class));
                request = OrderColumnConfigVO.class;
            }
            case "design" -> {
                service = fixture(DesignWorkorderServiceImpl.class);
                ReflectionTestUtils.setField(service, "designQueryHelper", fixture(DesignQueryHelper.class));
                request = SaveDesignColumnConfigDTO.class;
            }
            case "production" -> { service = fixture(ProductionRecordServiceImpl.class); request = SaveProductionColumnConfigDTO.class; }
            case "quality" -> { service = fixture(ProductionQcServiceImpl.class); request = SaveQcColumnConfigDTO.class; }
            case "warehouse" -> { service = fixture(WarehouseServiceImpl.class); request = SaveWarehouseColumnConfigDTO.class; }
            default -> throw new IllegalArgumentException(module);
        }
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(new com.baomidou.mybatisplus.core.MybatisConfiguration(), "preferences"),
                UserEntity.class);
        var user = new UserEntity();
        user.setId(44L);
        var settings = new BeanWrapperImpl(user);
        String property = module + "ColumnSettings";
        var defaultJson = """
                {"columns":[{"field":"publicOrderCode","label":"虚拟单号","visible":true,"sort":4,"width":170},
                            {"field":"patientName","label":"患者","visible":true,"sort":6,"extension":"default"}]}
                """;
        when(defaults.getConfigValue(module + ".column.config")).thenReturn(defaultJson);
        when(users.getById(44L)).thenReturn(user);
        when(users.updateById(any(UserEntity.class))).thenAnswer(call -> {
            var patch = new BeanWrapperImpl((UserEntity) call.getArgument(0));
            settings.setPropertyValue(property, patch.getPropertyValue(property));
            return true;
        });
        try (var login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(44L);
            var defaultColumns = read(service);
            assertEquals(label, defaultColumns.get(0).path("label").asText());
            assertEquals(key, defaultColumns.get(0).path("field").asText());
            var personal = """
                    {"layoutHint":{"density":3},"columns":[{"field":"publicOrderCode","label":"虚拟单号","visible":true,"sort":1},
                                {"field":"%s","label":"我的订单号","visible":false,"sort":2,"width":222,"fixed":"left",
                                 "custom":{"style":"code"}}]}
                    """.formatted(module.equals("warehouse") ? "orderCode" : key);
            settings.setPropertyValue(property, personal);
            var columns = read(service);
            assertEquals(2, columns.size());
            assertEquals("default", columns.get(1).path("extension").asText());
            assertEquals(key, columns.get(0).path("field").asText());
            assertEquals(222, columns.get(0).path("width").asInt());
            assertTrue(columns.get(0).path("visible").asBoolean());
            // Simulate an older client that only sends known column properties.
            var edit = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(personal);
            edit.remove("layoutHint");
            ((com.fasterxml.jackson.databind.node.ObjectNode) edit.get("columns").get(1)).remove("custom");
            var dto = json.treeToValue(edit, request);
            ReflectionTestUtils.invokeMethod(service, "saveColumnConfig", dto);
            var saved = json.readTree((String) settings.getPropertyValue(property));
            assertEquals(2, saved.path("version").asInt());
            assertEquals(3, saved.path("layoutHint").path("density").asInt());
            var reread = read(service);
            assertEquals(saved.path("columns"), reread);
            assertEquals("我的订单号", reread.get(0).path("label").asText());
            assertEquals("code", reread.get(0).path("custom").path("style").asText());
            assertFalse(reread.toString().contains("publicOrderCode"));

            // Round-trip the actual GET payload, including version, unrelated keys and widths.
            Object rawView = ReflectionTestUtils.invokeMethod(service, "getColumnConfig");
            ReflectionTestUtils.invokeMethod(service, "saveColumnConfig", json.convertValue(rawView, request));
            assertEquals(reread, read(service));

            settings.setPropertyValue(property, personal.replace("{\"layoutHint", "{\"version\":2,\"layoutHint")
                    .replace("\"visible\":true", "\"visible\":false"));
            JsonNode hidden = read(service);
            assertEquals(1, hidden.size());
            assertFalse(hidden.get(0).path("visible").asBoolean());

            var update = org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
            clearInvocations(users);
            ReflectionTestUtils.invokeMethod(service, "resetColumnConfig");
            verify(users).update(update.capture());
            var reset = update.getValue();
            assertTrue(reset.getSqlSet().replace("_", "").toLowerCase(java.util.Locale.ROOT)
                    .startsWith(property.toLowerCase(java.util.Locale.ROOT) + "="));
            assertTrue(reset.getSqlSegment().contains("id"));
            assertTrue(reset.getParamNameValuePairs().containsValue(44L));
            assertTrue(reset.getParamNameValuePairs().containsValue(null));
            settings.setPropertyValue(property, null);
            when(defaults.getConfigValue(module + ".column.config")).thenReturn(defaultJson.replace("170", "177"));
            assertEquals(177, read(service).get(0).path("width").asInt());
        }
    }

    private JsonNode read(Object service) {
        Object config = ReflectionTestUtils.invokeMethod(service, "getColumnConfig");
        return json.valueToTree(config).path("columns");
    }

    private <T> T fixture(Class<T> type) {
        var instance = mock(type, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(instance, "userService", users);
        ReflectionTestUtils.setField(instance, "objectMapper", json);
        if (org.springframework.util.ReflectionUtils.findField(type, "configService") != null) {
            ReflectionTestUtils.setField(instance, "configService", defaults);
        }
        return instance;
    }
}
