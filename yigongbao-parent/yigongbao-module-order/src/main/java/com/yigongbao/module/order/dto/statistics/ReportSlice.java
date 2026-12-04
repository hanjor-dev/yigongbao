package com.yigongbao.module.order.dto.statistics;

import java.time.LocalDateTime;

public record ReportSlice(LocalDateTime start, LocalDateTime end, ReportDimension dimension,
                          String projectId, String bodyPartId, int limit, long offset) {}
