package com.yigongbao.module.dashboard.screen.service;

import com.yigongbao.module.dashboard.screen.vo.ProductionScreenOverviewVO;

/**
 * 生产信息大屏展示端服务接口
 */
public interface IProductionScreenService {

    /**
     * 获取生产大屏实时聚合数据
     */
    ProductionScreenOverviewVO getOverview(ProductionScreenOverviewVO.OverviewQuery query);
}
