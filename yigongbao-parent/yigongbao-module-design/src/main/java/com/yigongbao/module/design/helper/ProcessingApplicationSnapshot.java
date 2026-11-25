package com.yigongbao.module.design.helper;

import com.yigongbao.module.design.vo.ProcessingApplicationVO.Header;
import com.yigongbao.module.design.vo.ProcessingApplicationVO.Item;
import java.time.LocalDateTime;
import java.util.List;

public record ProcessingApplicationSnapshot(Header header, LocalDateTime deliveryTime, String processingRequirements,
                                            String postalAddress, List<Item> items) {
    public ProcessingApplicationSnapshot {
        items = List.copyOf(items);
    }
}
