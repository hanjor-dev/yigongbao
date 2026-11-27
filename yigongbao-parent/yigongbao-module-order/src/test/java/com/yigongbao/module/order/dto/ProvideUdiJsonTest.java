package com.yigongbao.module.order.dto;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.module.order.dto.draft.CreateOrderDraftDTO;
import com.yigongbao.module.order.dto.modify.OrderModifyFullDTO;
import com.yigongbao.module.order.dto.order.CreateOrderDTO;
import com.yigongbao.module.order.dto.order.UpdateOrderDTO;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertThrows;

class ProvideUdiJsonTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(classes = {CreateOrderDraftDTO.class, CreateOrderDTO.class, OrderModifyFullDTO.class, UpdateOrderDTO.class})
    void rejectsFractionalFlagsInsteadOfTruncatingThem(Class<?> requestType) {
        assertThrows(JsonMappingException.class, () -> mapper.readValue("{\"provideUdi\":1.9}", requestType));
    }
}
