package com.yigongbao.module.dashboard.screen.service;

import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenAdminVO;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenContentVO;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenOverviewVO;

/**
 * 设计大屏展示端服务（实时概览、运营内容、在线心跳、运行参数配置）
 */
public interface IDesignScreenService {

    String KEY_OVERDUE_WARN_RATIO = "design.screen.overdue_warn_ratio";
    String KEY_DEFAULT_ESTIMATED_HOURS = "design.screen.default_estimated_hours";
    String KEY_ONLINE_TTL_SECONDS = "design.screen.online_ttl_seconds";
    String KEY_REFRESH_INTERVAL_SECONDS = "design.screen.refresh_interval_seconds";
    String KEY_PRODUCTION_DEFAULT_TIME_RANGE = "production.screen.default_time_range";
    String KEY_PRODUCTION_AUTO_SWITCH_ENABLED = "production.screen.auto_switch_enabled";
    String KEY_PRODUCTION_AUTO_SWITCH_INTERVAL_SECONDS = "production.screen.auto_switch_interval_seconds";

    DesignScreenOverviewVO getOverview(DesignScreenDTO.OverviewQuery query);

    DesignScreenContentVO getContent(DesignScreenDTO.ContentQuery query);

    void heartbeat(Long userId);

    void markOffline(Long userId);

    DesignScreenAdminVO.Config getConfig();

    DesignScreenAdminVO.Config updateConfig(DesignScreenDTO.ConfigUpdate dto);
}
