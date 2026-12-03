package com.yigongbao.module.production.qc.dto;

import lombok.Data;

/** 质检统计查询条件。 */
@Data
public class ProductionQcStatisticsQueryDTO {
    private String keyword;
    private String recordNo;
}
