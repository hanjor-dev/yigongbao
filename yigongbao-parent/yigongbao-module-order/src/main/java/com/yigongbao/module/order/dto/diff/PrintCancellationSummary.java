package com.yigongbao.module.order.dto.diff;

import lombok.Data;
import java.io.Serializable;
import java.util.List;

@Data
public class PrintCancellationSummary implements Serializable {
    private List<Card> cards = List.of();
    private int pieceCount;
    private int processCount;
    private String blockingReason;
    /** 核准时的订单类型，用于识别没有流转卡和文书的旧包生产分支。 */
    private Integer originalOrderType;
    private List<String> protectedPackageIds;

    @Data
    public static class Card implements Serializable {
        private String id;
        private String recordNo;
        private String packageId;
    }
}
