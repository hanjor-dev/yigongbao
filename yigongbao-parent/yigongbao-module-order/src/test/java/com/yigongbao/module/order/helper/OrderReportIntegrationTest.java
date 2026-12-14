package com.yigongbao.module.order.helper;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.enums.DataScopeTypeEnum;
import com.yigongbao.module.order.dto.statistics.OrderReportQuery;
import com.yigongbao.module.order.mapper.OrderReportMapper;
import com.yigongbao.module.order.service.OrderReportService;
import com.yigongbao.module.system.user.service.UserHospitalService;
import com.yigongbao.module.system.config.service.ConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;

@SpringBootTest(classes = OrderDataScopeIntegrationTest.TestApplication.class, properties = {
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema.sql",
        "spring.datasource.url=jdbc:h2:mem:order_report;MODE=MySQL;DATABASE_TO_UPPER=false",
        "mybatis-plus.mapper-locations=classpath*:mapper/**/*.xml",
        "spring.main.web-application-type=none"
})
@ActiveProfiles("test")
@Transactional
@Sql("/order-report-fixture.sql")
class OrderReportIntegrationTest {
    @Autowired private OrderReportMapper mapper;
    @Autowired private ObjectMapper json;

    private OrderReportService report;
    private OrderReportQuery query;
    private UserHospitalService hospitals;
    private ConfigService config;

    @BeforeEach
    void setUp() {
        hospitals = mock(UserHospitalService.class);
        config = mock(ConfigService.class);
        when(hospitals.getDataScopeType(71L)).thenReturn(DataScopeTypeEnum.SELF);
        OrderQueryHelper helper = new OrderQueryHelper(null, hospitals, null, config, null, json, null, null);
        report = new OrderReportService(mapper, helper, hospitals);
        query = new OrderReportQuery();
        query.setStartDate(LocalDate.of(2024, 5, 1));
        query.setEndDate(query.getStartDate());
    }

    @Test
    void overviewTrendAndSourcesReconcileAcrossBothPeriods() {
        try (MockedStatic<StpUtil> login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(71L);
            JsonNode overview = json.valueToTree(report.overview(query));
            assertThat(overview.at("/orders/current").asLong(-1)).isEqualTo(2);
            assertThat(overview.at("/orders/previous").asLong(-1)).isEqualTo(1);
            assertThat(overview.at("/doctors/current").asLong(-1)).isEqualTo(1);
            assertThat(overview.at("/urgentRate/current").asDouble(-1)).isEqualTo(50);
            JsonNode trend = json.valueToTree(report.trend(query));
            assertThat(trend.at("/current/0/count").asLong(-1)).isEqualTo(2);
            query.setDimension("hospital");
            JsonNode sources = json.valueToTree(report.sources(query));
            assertThat(row(sources, "2").get("delta").asLong()).isEqualTo(-1);
            query.setHospitalId("2");
            query.setPeriod("previous");
            JsonNode details = json.valueToTree(report.orders(query));
            assertThat(details.at("/records/0/orderCode").asText()).isEqualTo("PUB-B");
        }
    }

    @Test
    void itemCountsRespectOrderScopeAndBothFiltersMatchTheSameLine() {
        try (MockedStatic<StpUtil> login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(71L);
            query.setDimension("project");
            JsonNode items = json.valueToTree(report.items(query));
            assertThat(row(items, "1").get("current").asLong()).isEqualTo(1);
            assertThat(row(items, "1").get("currentLines").asLong()).isEqualTo(2);
            assertThat(items.at("/summary/current").asLong(-1)).isEqualTo(1);
            query.setProjectId("1");
            query.setBodyPartId("20");
            JsonNode details = json.valueToTree(report.orders(query));
            assertThat(details.path("total").asLong(-1)).isZero();
        }
    }

    private static JsonNode row(JsonNode page, String key) {
        return StreamSupport.stream(page.path("records").spliterator(), false)
                .filter(r -> key.equals(r.path("key").asText()))
                .findFirst().orElseThrow();
    }

    @Test
    void cutoffStaysFixedAcrossSummaryGroupsAndOrderPages() {
        try (MockedStatic<StpUtil> login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(71L);
            query.setCutoff(query.getEndDate().atTime(10, 0));
            var overview = report.overview(query);
            assertThat(overview.currentEnd()).isEqualTo(query.getCutoff());
            assertThat(overview.orders().current().longValue()).isEqualTo(1);
            assertThat(report.sources(query).records()).hasSize(1);
            assertThat(report.orders(query).total()).isEqualTo(1);
            query.setPageSize(1);
            query.setPageNum(2);
            assertThat(report.orders(query).records()).isEmpty();
        }
    }

    @Test
    void trendLimitsCalendarBucketsAndKeepsEachPeriodsDates() {
        try (MockedStatic<StpUtil> login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(71L);
            query.setStartDate(LocalDate.of(2024, 1, 1));
            query.setEndDate(LocalDate.of(2024, 12, 31));
            assertThat(report.trend(query).get("current")).hasSize(366);
            query.setEndDate(query.getEndDate().plusDays(1));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> report.trend(query))
                    .isInstanceOf(com.yigongbao.common.exception.BusinessException.class)
                    .hasMessageContaining("366");
            query.setStartDate(LocalDate.of(2024, 3, 1));
            query.setEndDate(LocalDate.of(2024, 3, 31));
            query.setGranularity("month");
            var trend = report.trend(query);
            assertThat(trend.get("current")).hasSize(1);
            assertThat(trend.get("previous")).extracting(OrderReportService.Bucket::startDate)
                    .containsExactly(LocalDate.of(2024, 1, 30), LocalDate.of(2024, 2, 1));
        }
    }

    @Test
    void configuredHospitalCanBeDrilledIntoByItsAuthorizedOperator() {
        when(hospitals.getDataScopeType(71L)).thenReturn(DataScopeTypeEnum.HOSPITALS);
        when(hospitals.getHospitalIdsByUserId(71L)).thenAnswer(invocation -> new ArrayList<>(List.of(2L)));
        when(config.getConfigValue(anyString())).thenReturn("1");
        try (MockedStatic<StpUtil> login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(71L);
            query.setDimension("hospital");
            JsonNode sources = json.valueToTree(report.sources(query));
            assertThat(row(sources, "1").get("current").asLong()).isEqualTo(1);
            query.setHospitalId("1");
            assertThat(report.orders(query).records()).extracting(OrderReportService.OrderRow::orderCode)
                    .containsExactly("PUB-A");
            query.setHospitalId("3");
            assertThat(report.orders(query).total()).isZero();
        }
    }

    @Test
    void explicitFiltersAndOptionsUseTheSameVisibleOrders() {
        try (MockedStatic<StpUtil> login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getLoginIdAsLong).thenReturn(71L);
            query.setDimension("hospital");
            assertThat(report.options(query)).extracting(OrderReportService.Option::key)
                    .containsExactlyInAnyOrder("1", "2", "__missing__");
            query.setIncludeTest(true);
            assertThat(report.orders(query).total()).isEqualTo(3);
            query.setExcludeCancelled(true);
            assertThat(report.orders(query).total()).isEqualTo(2);
            query.setBusinessType("11.2");
            assertThat(report.orders(query).records()).extracting(OrderReportService.OrderRow::orderCode)
                    .containsExactly("PUB-TEST");
            query.setHospitalId("3");
            assertThat(report.orders(query).total()).isZero();
        }
    }
}
