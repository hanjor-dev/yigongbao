package com.yigongbao.common.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;

import java.util.List;

/** 可视化模型列表响应，备注适用于整个列表。 */
@Getter
public final class VisualModelListResult<T> extends Result<List<T>> {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private final String remark;

    public VisualModelListResult(List<T> models, String remark) {
        super(models);
        this.remark = remark;
    }
}
