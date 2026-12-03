package com.yigongbao.module.production.record.vo;

import com.yigongbao.common.util.OrderDisplayColumns;
import lombok.Data;

import java.util.List;

/**
 * 生产流转卡列配置 VO
 *
 * @author hanjor
 * @date 2026-06-10
 */
@Data
public class ProductionColumnConfigVO extends OrderDisplayColumns.Configuration {

    /** 后端列配置结构版本，前端无需参与维护。 */
    private Integer version;

    private String module = "production";

    private List<ColumnItemVO> columns;

    public void setColumns(List<ColumnItemVO> columns) {
        this.columns = OrderDisplayColumns.merge(columns, "orderCode", "订单流水号");
    }

    @Data
    public static class ColumnItemVO extends OrderDisplayColumns.Extensible implements OrderDisplayColumns.Column {

        /** 字段名 */
        private String field;

        /** 列标题 */
        private String label;

        /** 是否可见 */
        private Boolean visible;

        /** 排序序号 */
        private Integer sort;

        /** 列宽度（px） */
        private Integer width;

        /** 固定位置：left / right / null */
        private String fixed;
    }
}
