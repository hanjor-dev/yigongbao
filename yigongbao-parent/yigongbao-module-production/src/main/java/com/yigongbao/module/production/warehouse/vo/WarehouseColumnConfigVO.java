package com.yigongbao.module.production.warehouse.vo;

import com.yigongbao.common.util.OrderDisplayColumns;
import lombok.Data;

import java.util.List;

/**
 * 仓储列表列配置 VO
 */
@Data
public class WarehouseColumnConfigVO extends OrderDisplayColumns.Configuration {

    /** 后端列配置结构版本，前端无需参与维护。 */
    private Integer version;

    private String module = "warehouse";

    private List<ColumnItemVO> columns;

    public void setColumns(List<ColumnItemVO> columns) {
        this.columns = OrderDisplayColumns.merge(columns, "orderNo", "订单号");
    }

    @Data
    public static class ColumnItemVO extends OrderDisplayColumns.Extensible implements OrderDisplayColumns.Column {
        private String field;
        private String label;
        private Boolean visible;
        private Integer sort;
        private Integer width;
        private String fixed;
    }
}
