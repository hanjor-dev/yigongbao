package com.yigongbao.module.production.record.dto;

import com.yigongbao.common.util.OrderDisplayColumns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 保存生产流转卡列配置参数
 *
 * @author hanjor
 * @date 2026-06-10
 */
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"module", "version"})
@Data
public class SaveProductionColumnConfigDTO extends OrderDisplayColumns.Extensible {

    @NotNull(message = "列配置不能为空")
    private List<ColumnItemDTO> columns;

    public void setColumns(List<ColumnItemDTO> columns) {
        this.columns = OrderDisplayColumns.merge(columns, "orderCode", "订单流水号");
    }

    @Data
    public static class ColumnItemDTO extends OrderDisplayColumns.Extensible implements OrderDisplayColumns.Column {

        @NotBlank(message = "字段名不能为空")
        private String field;

        @NotBlank(message = "列标题不能为空")
        private String label;

        @NotNull(message = "是否可见不能为空")
        private Boolean visible;

        @NotNull(message = "排序序号不能为空")
        private Integer sort;

        private Integer width;

        /** 固定位置：left / right / null */
        private String fixed;
    }
}
