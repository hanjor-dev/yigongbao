package com.yigongbao.module.order.dto.statistics;

import java.time.LocalDate;
import java.time.LocalDateTime;
import org.springframework.format.annotation.DateTimeFormat;
import lombok.Data;

@Data
public class OrderReportQuery {
    private LocalDate startDate;
    private LocalDate endDate;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime cutoff;
    private String areaId, orgId, hospitalId, hospitalDeptId, doctorId, operatorDeptId;
    private String orderType, businessType, isUrgent, needsPhysicalDelivery, projectId, bodyPartId;
    private boolean excludeCancelled;
    private boolean includeTest;
    private int pageNum = 1;
    private int pageSize = 20;
    private String sortBy = "current";
    private String sortOrder = "desc";
    private String dimension;
    private String period = "current";
    private String granularity = "day";
}

