package com.yigongbao.module.order.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

/** 保留 JSON 整数语义，防止 Jackson 将小数截断成有效的勾选值。 */
public class ProvideUdiDeserializer extends JsonDeserializer<Integer> {
    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (!parser.isExpectedNumberIntToken()) {
            return context.reportInputMismatch(Integer.class, "提供UDI码必须为整数0或1");
        }
        return parser.getIntValue();
    }
}
