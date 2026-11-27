package com.yigongbao.module.design.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.yigongbao.module.design.vo.ProcessingApplicationVO.Header;
import java.io.IOException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDateTime;
import java.util.List;

public record ProcessingApplicationSaveDTO(@NotNull @Min(0) Integer expectedRevision,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime deliveryTime,
        @Size(max = 16000) String processingRequirements, @Size(max = 16000) String postalAddress,
        @NotNull @Size(max = 99) List<@NotNull @Valid Item> items, Header confirmedHeader) {
    public ProcessingApplicationSaveDTO(Integer expectedRevision, LocalDateTime deliveryTime, String processingRequirements,
                                       String postalAddress, List<Item> items) {
        this(expectedRevision, deliveryTime, processingRequirements, postalAddress, items, null);
    }
    public record Item(Long id, Long packageFileId, @Size(max = 32) String materialCode,
                       @Min(1) @Max(99) @JsonDeserialize(using = QuantityDeserializer.class) Integer quantity,
                       @Size(max = 500) String remark, @Size(max = 64) String groupKey, @Size(max = 32) String productCategory,
                       Long productId, Long specId, @Size(max = 32) String colorCode) {
        public Item(Long id, Long packageFileId, String materialCode, Integer quantity, String remark) {
            this(id, packageFileId, materialCode, quantity, remark, null, null, null, null, null);
        }
    }

    public static class QuantityDeserializer extends JsonDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.isExpectedNumberIntToken()) return context.reportInputMismatch(Integer.class, "加工数量须为整数");
            return parser.getIntValue();
        }
    }
}
