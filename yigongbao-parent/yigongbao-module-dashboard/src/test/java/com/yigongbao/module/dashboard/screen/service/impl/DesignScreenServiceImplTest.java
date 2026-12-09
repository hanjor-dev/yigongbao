package com.yigongbao.module.dashboard.screen.service.impl;

import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenErrorRecordEntity;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenNoticeEntity;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenVideoEntity;
import com.yigongbao.module.dashboard.screen.mapper.*;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenContentVO;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenOverviewVO;
import com.yigongbao.module.system.config.entity.ConfigEntity;
import com.yigongbao.module.system.config.mapper.ConfigMapper;
import com.yigongbao.module.system.dict.entity.DictEntity;
import com.yigongbao.module.system.dict.mapper.DictMapper;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DesignScreenServiceImplTest {

    @Mock
    private DesignScreenQueryMapper queryMapper;
    @Mock
    private DesignScreenErrorRecordMapper errorRecordMapper;
    @Mock
    private DesignScreenNoticeMapper noticeMapper;
    @Mock
    private DesignScreenVideoMapper videoMapper;
    @Mock
    private UserMapper userMapper;
    @Mock
    private DictMapper dictMapper;
    @Mock
    private ConfigMapper configMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @InjectMocks
    private DesignScreenServiceImpl screenService;

    @Test
    @SuppressWarnings("unchecked")
    void getOverview_computesPipelineStats80PercentOverdueAndPriority() {
        ConfigEntity ratioCfg = new ConfigEntity();
        ratioCfg.setConfigKey("design.screen.overdue_warn_ratio");
        ratioCfg.setConfigValue("0.8");
        when(configMapper.selectList(any())).thenReturn(List.of(ratioCfg));

        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.multiGet(any())).thenReturn(Arrays.asList("1700000000000", null));

        UserEntity d1 = new UserEntity();
        d1.setId(101L);
        d1.setRealName("张工");
        d1.setSpecialty("7.1");
        d1.setRoleCode("designer");
        d1.setStatus(1);

        UserEntity d2 = new UserEntity();
        d2.setId(102L);
        d2.setRealName("李工");
        d2.setSpecialty("7.2");
        d2.setRoleCode("designer");
        d2.setStatus(1);
        when(userMapper.selectList(any())).thenReturn(List.of(d1, d2));

        DictEntity dict1 = new DictEntity();
        dict1.setDictCode("7.1");
        dict1.setDictName("头部方向");
        DictEntity dict2 = new DictEntity();
        dict2.setDictCode("7.2");
        dict2.setDictName("骨科方向");
        when(dictMapper.selectList(any())).thenReturn(List.of(dict1, dict2));

        LocalDateTime now = LocalDateTime.now();

        DesignScreenQueryMapper.ActiveOrderMetricRow o1 = new DesignScreenQueryMapper.ActiveOrderMetricRow();
        o1.setOrderId(1L);
        o1.setOrderCode("ORD001");
        o1.setPatientName("王建国");
        o1.setDesignerId(101L);
        o1.setDesignerName("张工");
        o1.setIsUrgent(1);
        o1.setStatus(2020);
        o1.setCreateTime(now.minusHours(3));
        o1.setDesignStartTime(now.minusMinutes(102)); // 1.7h >= 2.0 * 0.8
        o1.setItemCount(2);
        o1.setTotalEstimatedHours(new BigDecimal("2.0"));
        o1.setTotalPoints(5);

        DesignScreenQueryMapper.ActiveOrderMetricRow o2 = new DesignScreenQueryMapper.ActiveOrderMetricRow();
        o2.setOrderId(2L);
        o2.setOrderCode("ORD002");
        o2.setPatientName("李芳");
        o2.setDesignerId(102L);
        o2.setDesignerName("李工");
        o2.setIsUrgent(0);
        o2.setStatus(2020);
        o2.setCreateTime(now.minusHours(2));
        o2.setDesignStartTime(now.minusMinutes(60)); // 1.0h < 1.6h
        o2.setItemCount(1);
        o2.setTotalEstimatedHours(new BigDecimal("2.0"));
        o2.setTotalPoints(3);

        DesignScreenQueryMapper.ActiveOrderMetricRow o3 = new DesignScreenQueryMapper.ActiveOrderMetricRow();
        o3.setOrderId(3L);
        o3.setOrderCode("ORD003");
        o3.setPatientName("陈某");
        o3.setDesignerId(101L);
        o3.setDesignerName("张工");
        o3.setIsUrgent(0);
        o3.setStatus(2010);
        o3.setCreateTime(now.minusHours(5));
        o3.setDesignAuditTime(now.minusHours(4));
        o3.setItemCount(1);
        o3.setTotalEstimatedHours(new BigDecimal("1.0"));
        o3.setTotalPoints(2);

        DesignScreenQueryMapper.ActiveOrderMetricRow o4 = new DesignScreenQueryMapper.ActiveOrderMetricRow();
        o4.setOrderId(4L);
        o4.setOrderCode("ORD004");
        o4.setPatientName("周某");
        o4.setIsUrgent(0);
        o4.setStatus(1020);
        o4.setCreateTime(now.minusMinutes(90));
        o4.setItemCount(1);
        o4.setTotalEstimatedHours(new BigDecimal("1.5"));
        o4.setTotalPoints(2);

        when(queryMapper.selectActiveDesignPipelineOrders()).thenReturn(List.of(o1, o2, o3, o4));
        when(queryMapper.countPendingDownloadOrders()).thenReturn(2L);
        when(queryMapper.countPendingPrintOrders()).thenReturn(4L);
        when(queryMapper.countDesigningAtSnapshot(any())).thenReturn(1L);
        when(queryMapper.countNewOrdersBetween(any(), any())).thenReturn(10L);
        when(queryMapper.countUrgentOrdersBetween(any(), any())).thenReturn(3L);

        DesignScreenOverviewVO vo = screenService.getOverview(new DesignScreenDTO.OverviewQuery());

        assertNotNull(vo);
        assertEquals(1L, vo.getMainStats().getPendingAuditCount());
        assertEquals(1L, vo.getMainStats().getPendingDesignCount());
        assertEquals(2L, vo.getMainStats().getDesigningCount());
        assertEquals(6L, vo.getMainStats().getPendingProductionCount());
        assertEquals(10L, vo.getTodayStats().getTodayNewCount());
        assertEquals(3L, vo.getTodayStats().getTodayUrgentCount());
        assertEquals(7L, vo.getTodayStats().getTodayNormalCount());
        assertEquals(1, vo.getOnlineStats().getOnlineCount());
        assertEquals(1, vo.getOnlineStats().getTotalOverdueWarningCount());
        assertEquals("张工", vo.getDesignerTasks().get(0).getDesignerName());
        assertEquals("头部方向", vo.getDesignerTasks().get(0).getSpecialtyNames());
        assertTrue(vo.getPriorityOrders().get(0).getIsOverdue());
        assertEquals("待分配", vo.getPriorityOrders().get(3).getDesignerName());
    }

    @Test
    void getContent_returnsMonthlyErrorsNoticesAndPermanentVideos() {
        DesignScreenErrorRecordEntity err = new DesignScreenErrorRecordEntity();
        err.setId(1L);
        err.setOccurTime(LocalDateTime.of(2026, 12, 2, 10, 0));
        err.setOccurMonth("2026-12");
        err.setDesignerName("张工");
        err.setProjectName("下颌骨重建");
        err.setOrderCode("ORD001");
        err.setPatientName("王某");
        err.setErrorType("尺寸偏差");
        err.setErrorDesc("偏移1.2mm");
        err.setErrorLevel("一般");
        err.setDeductPoints(new BigDecimal("3.00"));
        err.setHandleMethod("返工重做");
        err.setRecorderName("李主管");
        err.setImpactAssessment("未影响交付");
        when(errorRecordMapper.selectList(any())).thenReturn(List.of(err));

        DesignScreenNoticeEntity notice = new DesignScreenNoticeEntity();
        notice.setId(10L);
        notice.setCategory("TRAINING");
        notice.setTitle("设计规范培训");
        notice.setContent("周五14:00三楼会议室");
        notice.setIsTop(1);
        notice.setCreateTime(LocalDateTime.of(2026, 12, 3, 9, 0));
        when(noticeMapper.selectList(any())).thenReturn(List.of(notice));

        DesignScreenVideoEntity video = new DesignScreenVideoEntity();
        video.setId(20L);
        video.setTitle("标准操作演示");
        video.setSourceType(1);
        video.setVideoUrl("https://cdn.example.com/demo.mp4");
        video.setSortOrder(1);
        when(videoMapper.selectList(any())).thenReturn(List.of(video));

        DesignScreenDTO.ContentQuery query = new DesignScreenDTO.ContentQuery();
        query.setMonth("2026-12");
        DesignScreenContentVO content = screenService.getContent(query);

        assertEquals("2026-12", content.getErrorMonth());
        assertEquals(1, content.getErrorSummary().getTotalCount());
        assertEquals(new BigDecimal("3.00"), content.getErrorSummary().getTotalDeductPoints());
        assertEquals("培训安排", content.getNotices().get(0).getCategoryName());
        assertEquals("https://cdn.example.com/demo.mp4", content.getVideos().get(0).getVideoUrl());
    }
}
