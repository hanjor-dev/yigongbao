package com.yigongbao.module.production.qc.vo;

import com.yigongbao.common.util.OrderDisplayColumns;
import lombok.Data;

import java.util.List;

/**
 * 质检列表列配置 VO
 */
@Data
public class QcColumnConfigVO extends OrderDisplayColumns.Configuration {

    /** 后端列配置结构版本，前端无需参与维护。 */
    private Integer version;

    private String module = "quality";

    private List<ColumnItemVO> columns;

    public void setColumns(List<ColumnItemVO> columns) {
        this.columns = OrderDisplayColumns.merge(columns, "orderCode", "订单号");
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
