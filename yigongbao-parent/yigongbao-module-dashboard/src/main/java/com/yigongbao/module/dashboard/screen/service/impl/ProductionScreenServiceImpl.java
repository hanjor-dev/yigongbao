package com.yigongbao.module.dashboard.screen.service.impl;

import com.yigongbao.module.dashboard.enums.TimeRangeEnum;
import com.yigongbao.module.dashboard.screen.mapper.ProductionScreenQueryMapper;
import com.yigongbao.module.dashboard.screen.mapper.ProductionScreenQueryMapper.*;
import com.yigongbao.module.dashboard.screen.service.IProductionScreenService;
import com.yigongbao.module.dashboard.screen.vo.ProductionScreenOverviewVO;
import com.yigongbao.module.dashboard.screen.vo.ProductionScreenOverviewVO.*;
import com.yigongbao.module.dashboard.util.TimeRangeUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 生产信息大屏展示端服务实现
 */
@Service
@RequiredArgsConstructor
public class ProductionScreenServiceImpl implements IProductionScreenService {

    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int DEFAULT_REFRESH_SECONDS = 30;
    private static final int DEFAULT_WORK_ORDER_LIMIT = 10;
    private static final int MAX_WORK_ORDER_LIMIT = 50;
    private static final int DEFAULT_PENDING_PRINT_TIMEOUT_MINUTES = 10;
    private static final int DEFAULT_PRINTING_TIMEOUT_MINUTES = 240;

    private final ProductionScreenQueryMapper queryMapper;

    @Override
    public ProductionScreenOverviewVO getOverview(OverviewQuery query) {
        String rawRange = query != null && query.getTimeRange() != null
                ? query.getTimeRange().trim().toLowerCase(Locale.ROOT)
                : "week";
        TimeRangeEnum timeRange = resolveTimeRange(rawRange);
        String granularity = toGranularity(timeRange);
        Long centerId = query != null ? query.getCenterId() : null;
        int workOrderLimit = normalizeLimit(query != null ? query.getWorkOrderLimit() : null);

        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        LocalDateTime todayStart = today.atStartOfDay();
        LocalDateTime todayEnd = today.plusDays(1).atStartOfDay();
        LocalDateTime yesterdayStart = today.minusDays(1).atStartOfDay();

        // 1. 当前周期 & 上一对比周期
        LocalDateTime[] currentRange = TimeRangeUtil.getStartAndEndExclusiveTime(timeRange, null, null);
        LocalDateTime[] prevRange = resolvePreviousRange(timeRange, currentRange[0], currentRange[1]);

        PeriodStatsRow currentStats = safeStats(queryMapper.selectPeriodStats(currentRange[0], currentRange[1], centerId));
        PeriodStatsRow prevStats = safeStats(queryMapper.selectPeriodStats(prevRange[0], prevRange[1], centerId));

        // 2. 今日概况 & 工序分布（前5道实时在制，入库完成固定按当天）
        PeriodStatsRow todayPeriodStats = safeStats(queryMapper.selectPeriodStats(todayStart, todayEnd, centerId));
        PeriodStatsRow yesterdayPeriodStats = safeStats(queryMapper.selectPeriodStats(yesterdayStart, todayStart, centerId));
        long todayCompleted = safeLong(queryMapper.selectCompletedCountByUpdateTime(todayStart, todayEnd, centerId));
        long yesterdayCompleted = safeLong(queryMapper.selectCompletedCountByUpdateTime(yesterdayStart, todayStart, centerId));

        ProcessCountsRow processCounts = queryMapper.selectProcessCounts(todayStart, todayEnd, centerId);
        if (processCounts == null) {
            processCounts = new ProcessCountsRow();
        }
        ActiveCountsRow yesterdayActive = queryMapper.selectYesterdayActiveCounts(todayStart, centerId);
        if (yesterdayActive == null) {
            yesterdayActive = new ActiveCountsRow();
        }

        // 3. 产能趋势
        List<CapacityBucketRow> bucketRows = queryMapper.selectCapacityBuckets(granularity, currentRange[0], currentRange[1], centerId);

        // 4. 加工中心、设备、打印中任务与超时告警
        List<CenterRow> centerRows = queryMapper.selectActiveCenters(centerId);
        List<DeviceRow> deviceRows = queryMapper.selectAllDevices(centerId);
        List<PrintingRecordRow> printingRecords = queryMapper.selectPrintingRecords(centerId);
        int pendingTimeoutMinutes = readConfigMinutes("production.pending.print.timeout.minutes", DEFAULT_PENDING_PRINT_TIMEOUT_MINUTES);
        int printingTimeoutMinutes = readConfigMinutes("production.printing.timeout.minutes", DEFAULT_PRINTING_TIMEOUT_MINUTES);
        List<CenterTimeoutRow> timeoutRows = queryMapper.selectCenterTimeoutCounts(
                centerId,
                now.minusMinutes(pendingTimeoutMinutes),
                now.minusMinutes(printingTimeoutMinutes)
        );

        // 5. 实时工单（加急置顶，其余按最新时间倒序）
        List<WorkOrderRow> workOrderRows = queryMapper.selectLatestWorkOrders(centerId, workOrderLimit);

        // 6. 组装响应
        ProductionScreenOverviewVO vo = new ProductionScreenOverviewVO();
        vo.setServerTime(now.format(DATETIME_FMT));
        vo.setRefreshIntervalSeconds(DEFAULT_REFRESH_SECONDS);
        vo.setStats(buildProductionStats(currentStats, prevStats));
        vo.setTodayStats(buildTodayStats(todayPeriodStats, yesterdayPeriodStats, todayCompleted, yesterdayCompleted, processCounts, yesterdayActive));
        vo.setProcessSteps(buildProcessSteps(processCounts));
        vo.setDayCapacity(buildDayCapacity(granularity, bucketRows));

        DeviceBuildResult deviceResult = buildDevicesAndCenters(centerRows, deviceRows, printingRecords, timeoutRows);
        vo.setDeviceSummary(deviceResult.summary);
        vo.setCenters(deviceResult.centers);

        vo.setOrderDistribution(buildOrderDistribution(currentStats));
        vo.setCoreMetrics(buildCoreMetrics(currentStats, deviceResult.summary));
        vo.setWorkOrders(buildWorkOrders(workOrderRows, deviceResult.deviceProcessingMinutesMap, now));

        return vo;
    }

    private TimeRangeEnum resolveTimeRange(String raw) {
        return switch (raw) {
            case "today" -> TimeRangeEnum.TODAY;
            case "month" -> TimeRangeEnum.MONTH;
            case "year" -> TimeRangeEnum.YEAR;
            default -> TimeRangeEnum.WEEK;
        };
    }

    private String toGranularity(TimeRangeEnum range) {
        return switch (range) {
            case TODAY -> "today";
            case MONTH -> "month";
            case YEAR -> "year";
            default -> "week";
        };
    }

    private LocalDateTime[] resolvePreviousRange(TimeRangeEnum range, LocalDateTime start, LocalDateTime end) {
        return switch (range) {
            case TODAY -> new LocalDateTime[]{start.minusDays(1), end.minusDays(1)};
            case WEEK -> new LocalDateTime[]{start.minusWeeks(1), end.minusWeeks(1)};
            case MONTH -> new LocalDateTime[]{start.minusMonths(1), start};
            case YEAR -> new LocalDateTime[]{start.minusYears(1), start};
            default -> new LocalDateTime[]{start.minusWeeks(1), end.minusWeeks(1)};
        };
    }

    private ProductionStatsVO buildProductionStats(PeriodStatsRow curr, PeriodStatsRow prev) {
        long currTotal = safeLong(curr.getTotalOrders());
        long prevTotal = safeLong(prev.getTotalOrders());
        long currUrgent = safeLong(curr.getUrgentOrders());
        long prevUrgent = safeLong(prev.getUrgentOrders());
        long currProducts = safeLong(curr.getTotalProducts());
        long prevProducts = safeLong(prev.getTotalProducts());

        double currRate = currTotal > 0 ? round1(safeLong(curr.getCompletedOrders()) * 100.0 / currTotal) : 0.0;
        double prevRate = prevTotal > 0 ? round1(safeLong(prev.getCompletedOrders()) * 100.0 / prevTotal) : 0.0;

        StatsChangesVO changes = new StatsChangesVO();
        changes.setTotalOrders(calcPctChange(currTotal, prevTotal));
        changes.setUrgentOrders(calcPctChange(currUrgent, prevUrgent));
        changes.setTotalProducts(calcPctChange(currProducts, prevProducts));
        changes.setCompletionRate(round1(currRate - prevRate));

        ProductionStatsVO stats = new ProductionStatsVO();
        stats.setTotalOrders(currTotal);
        stats.setUrgentOrders(currUrgent);
        stats.setTotalProducts(currProducts);
        stats.setCompletionRate(currRate);
        stats.setChanges(changes);
        return stats;
    }

    private TodayStatsVO buildTodayStats(PeriodStatsRow todayStats,
                                         PeriodStatsRow yesterdayStats,
                                         long todayCompleted,
                                         long yesterdayCompleted,
                                         ProcessCountsRow processCounts,
                                         ActiveCountsRow yesterdayActive) {
        long todayOrders = safeLong(todayStats.getTotalOrders());
        long yesterdayOrders = safeLong(yesterdayStats.getTotalOrders());
        long inProgress = safeLong(processCounts.getActiveTotal());
        long urgent = safeLong(processCounts.getActiveUrgent());
        long prevInProgress = safeLong(yesterdayActive.getActiveTotal());
        long prevUrgent = safeLong(yesterdayActive.getActiveUrgent());

        TodayChangesVO changes = new TodayChangesVO();
        changes.setTodayOrders(calcPctChange(todayOrders, yesterdayOrders));
        changes.setCompleted(calcPctChange(todayCompleted, yesterdayCompleted));
        changes.setInProgress(calcPctChange(inProgress, prevInProgress));
        changes.setUrgent(urgent - prevUrgent);

        TodayStatsVO vo = new TodayStatsVO();
        vo.setTodayOrders(todayOrders);
        vo.setCompleted(todayCompleted);
        vo.setInProgress(inProgress);
        vo.setUrgent(urgent);
        vo.setChanges(changes);
        return vo;
    }

    private List<ProcessStepVO> buildProcessSteps(ProcessCountsRow row) {
        long pendingPrint = safeLong(row.getPendingPrint());
        long printing = safeLong(row.getPrinting());
        long postProcessing = safeLong(row.getPostProcessing());
        long qc = safeLong(row.getQc());
        long packing = safeLong(row.getPacking());
        long completedToday = safeLong(row.getCompletedToday());

        long maxCount = Math.max(1L, Math.max(
                Math.max(Math.max(pendingPrint, printing), Math.max(postProcessing, qc)),
                Math.max(packing, completedToday)
        ));

        return List.of(
                makeStep("待打印", "⬡", "printing", "blue", pendingPrint, maxCount),
                makeStep("打印中", "⬢", "printing", "blue", printing, maxCount),
                makeStep("后处理中", "◇", "post", "yellow", postProcessing, maxCount),
                makeStep("质检中", "◈", "qc", "purple", qc, maxCount),
                makeStep("包装中", "◆", "pack", "green", packing, maxCount),
                makeStep("入库完成", "⬟", "storage", "cyan", completedToday, maxCount)
        );
    }

    private ProcessStepVO makeStep(String name, String icon, String iconClass, String barClass, long count, long maxCount) {
        ProcessStepVO step = new ProcessStepVO();
        step.setName(name);
        step.setIcon(icon);
        step.setIconClass(iconClass);
        step.setBarClass(barClass);
        step.setCount(count);
        step.setPercentage(count <= 0 ? 0 : (int) Math.min(100, Math.round(count * 100.0 / maxCount)));
        return step;
    }

    private List<CapacityBarVO> buildDayCapacity(String granularity, List<CapacityBucketRow> rows) {
        Map<Integer, Long> bucketMap = new HashMap<>();
        if (rows != null) {
            for (CapacityBucketRow row : rows) {
                if (row.getBucketKey() != null) {
                    bucketMap.put(row.getBucketKey(), safeLong(row.getTotalValue()));
                }
            }
        }

        List<String> labels = new ArrayList<>();
        List<Integer> keys = new ArrayList<>();
        switch (granularity) {
            case "today" -> {
                String[] slots = {"0-4时", "4-8时", "8-12时", "12-16时", "16-20时", "20-24时"};
                for (int i = 0; i < slots.length; i++) {
                    labels.add(slots[i]);
                    keys.add(i);
                }
            }
            case "month" -> {
                for (int i = 1; i <= 5; i++) {
                    labels.add("第" + i + "周");
                    keys.add(i);
                }
            }
            case "year" -> {
                for (int i = 1; i <= 12; i++) {
                    labels.add(i + "月");
                    keys.add(i);
                }
            }
            default -> {
                String[] days = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
                for (int i = 0; i < days.length; i++) {
                    labels.add(days[i]);
                    keys.add(i);
                }
            }
        }

        long maxVal = 0L;
        for (Integer key : keys) {
            maxVal = Math.max(maxVal, bucketMap.getOrDefault(key, 0L));
        }

        String[] gradients = {"blue", "cyan", "purple"};
        List<CapacityBarVO> result = new ArrayList<>(keys.size());
        for (int i = 0; i < keys.size(); i++) {
            long val = bucketMap.getOrDefault(keys.get(i), 0L);
            int height = maxVal <= 0 ? 20 : (int) Math.max(20, Math.round(20 + (val * 80.0 / maxVal)));

            CapacityBarVO bar = new CapacityBarVO();
            bar.setLabel(labels.get(i));
            bar.setValue(val);
            bar.setHeight(height);
            bar.setGradient(gradients[i % gradients.length]);
            result.add(bar);
        }
        return result;
    }

    private DeviceBuildResult buildDevicesAndCenters(List<CenterRow> centerRows,
                                                     List<DeviceRow> deviceRows,
                                                     List<PrintingRecordRow> printingRecords,
                                                     List<CenterTimeoutRow> timeoutRows) {
        Map<Long, PrintingRecordRow> printingByDeviceId = new HashMap<>();
        Map<String, PrintingRecordRow> printingByDeviceCode = new HashMap<>();
        if (printingRecords != null) {
            for (PrintingRecordRow pr : printingRecords) {
                if (pr.getPrintDeviceId() != null) {
                    printingByDeviceId.putIfAbsent(pr.getPrintDeviceId(), pr);
                }
                if (pr.getPrintDeviceCode() != null && !pr.getPrintDeviceCode().isBlank()) {
                    printingByDeviceCode.putIfAbsent(pr.getPrintDeviceCode(), pr);
                }
            }
        }

        Map<Long, CenterTimeoutRow> timeoutMap = new HashMap<>();
        if (timeoutRows != null) {
            for (CenterTimeoutRow tr : timeoutRows) {
                if (tr.getCenterId() != null) {
                    timeoutMap.put(tr.getCenterId(), tr);
                }
            }
        }

        Map<Long, List<DeviceRow>> devicesByCenter = new LinkedHashMap<>();
        Map<Long, Integer> deviceProcessingMinutesMap = new HashMap<>();
        int onlineCount = 0;
        int runningCount = 0;
        int offlineCount = 0;

        if (deviceRows != null) {
            for (DeviceRow d : deviceRows) {
                if (d.getId() != null && d.getProcessingMinutes() != null) {
                    deviceProcessingMinutesMap.put(d.getId(), d.getProcessingMinutes());
                }
                boolean isOffline = isDeviceOffline(d);
                if (isOffline) {
                    offlineCount++;
                } else {
                    onlineCount++;
                    if (Integer.valueOf(1).equals(d.getState())) {
                        runningCount++;
                    }
                }
                if (d.getCenterId() != null) {
                    devicesByCenter.computeIfAbsent(d.getCenterId(), k -> new ArrayList<>()).add(d);
                }
            }
        }

        DeviceSummaryVO summary = new DeviceSummaryVO();
        summary.setOnline(onlineCount);
        summary.setRunning(runningCount);
        summary.setOffline(offlineCount);

        List<CenterStatusVO> centers = new ArrayList<>();
        if (centerRows != null) {
            for (CenterRow c : centerRows) {
                List<DeviceRow> centerDevices = devicesByCenter.getOrDefault(c.getId(), Collections.emptyList());
                // 运行/报警设备排在前面，离线靠后，便于大屏首屏聚焦活跃设备
                centerDevices.sort(Comparator.comparingInt(this::deviceSortPriority).thenComparing(DeviceRow::getId));

                List<DeviceItemVO> itemVOs = new ArrayList<>(centerDevices.size());
                List<String> alerts = new ArrayList<>();
                boolean hasAlarm = false;
                int centerOfflineCount = 0;

                for (DeviceRow d : centerDevices) {
                    DeviceItemVO item = new DeviceItemVO();
                    item.setDeviceId(d.getDeviceId());
                    String displayName = (d.getDeviceName() != null && !d.getDeviceName().isBlank())
                            ? d.getDeviceName()
                            : d.getDeviceId();
                    item.setName(displayName);

                    int state = d.getState() != null ? d.getState() : 0;
                    if (isDeviceOffline(d)) {
                        item.setStatus("offline");
                        item.setTask("离线");
                        centerOfflineCount++;
                    } else if (state == 3) {
                        item.setStatus("offline");
                        item.setTask("设备报警");
                        hasAlarm = true;
                        alerts.add(displayName + " 设备报警");
                    } else if (state == 1) {
                        item.setStatus("busy");
                        PrintingRecordRow pr = printingByDeviceId.get(d.getId());
                        if (pr == null && d.getDeviceId() != null) {
                            pr = printingByDeviceCode.get(d.getDeviceId());
                        }
                        if (pr != null && pr.getProductionBatchNo() != null && !pr.getProductionBatchNo().isBlank()) {
                            item.setTask("批次#" + pr.getProductionBatchNo());
                        } else if (pr != null && pr.getRecordNo() != null) {
                            item.setTask(pr.getRecordNo());
                        } else {
                            item.setTask("工作中");
                        }
                    } else if (state == 4) {
                        item.setStatus("idle");
                        item.setTask("暂停");
                    } else if (state == 5) {
                        item.setStatus("online");
                        item.setTask("准备就绪");
                    } else {
                        item.setStatus("online");
                        item.setTask("空闲");
                    }
                    itemVOs.add(item);
                }

                if (Integer.valueOf(0).equals(c.getConnectionStatus())) {
                    alerts.add(0, "加工中心通讯断开");
                }
                if (centerOfflineCount > 0) {
                    alerts.add(centerOfflineCount + " 台设备通讯离线");
                }
                CenterTimeoutRow timeout = timeoutMap.get(c.getId());
                if (timeout != null) {
                    if (safeLong(timeout.getPendingTimeoutCount()) > 0) {
                        alerts.add(timeout.getPendingTimeoutCount() + " 个待打印工单超时");
                    }
                    if (safeLong(timeout.getPrintingTimeoutCount()) > 0) {
                        alerts.add(timeout.getPrintingTimeoutCount() + " 个打印中工单超时");
                    }
                }

                String centerStatus;
                if (Integer.valueOf(0).equals(c.getConnectionStatus()) || hasAlarm) {
                    centerStatus = "error";
                } else if (!alerts.isEmpty()) {
                    centerStatus = "warning";
                } else {
                    centerStatus = "online";
                }

                CenterStatusVO centerVO = new CenterStatusVO();
                centerVO.setCenterId(c.getId());
                centerVO.setName(c.getCenterName());
                centerVO.setStatus(centerStatus);
                centerVO.setDevices(itemVOs);
                centerVO.setAlerts(alerts);
                centers.add(centerVO);
            }
        }

        return new DeviceBuildResult(summary, centers, deviceProcessingMinutesMap);
    }

    private boolean isDeviceOffline(DeviceRow d) {
        return !Integer.valueOf(1).equals(d.getConnectionStatus()) || Integer.valueOf(6).equals(d.getState());
    }

    private int deviceSortPriority(DeviceRow d) {
        if (isDeviceOffline(d)) {
            return 5;
        }
        int state = d.getState() != null ? d.getState() : 0;
        return switch (state) {
            case 3 -> 0; // 报警最先
            case 1 -> 1; // 运行中
            case 4 -> 2; // 暂停
            case 5 -> 3; // 准备就绪
            default -> 4; // 空闲/完成
        };
    }

    private OrderDistributionVO buildOrderDistribution(PeriodStatsRow stats) {
        long medicalCount = safeLong(stats.getMedicalCount());
        long nonMedicalCount = safeLong(stats.getNonMedicalCount());
        long total = medicalCount + nonMedicalCount;
        int medicalPct = total > 0 ? (int) Math.round(medicalCount * 100.0 / total) : 0;
        int nonMedicalPct = total > 0 ? (100 - medicalPct) : 0;

        OrderDistributionVO vo = new OrderDistributionVO();
        vo.setTotal(total);
        vo.setMedicalCount(medicalCount);
        vo.setNonMedicalCount(nonMedicalCount);
        vo.setMedical(medicalPct);
        vo.setNonMedical(nonMedicalPct);
        return vo;
    }

    private List<CoreMetricVO> buildCoreMetrics(PeriodStatsRow stats, DeviceSummaryVO deviceSummary) {
        double avgPrintHours = stats.getAvgPrintMinutes() != null ? round1(stats.getAvgPrintMinutes() / 60.0) : 0.0;

        long qualified = safeLong(stats.getQualifiedCount());
        long unqualified = safeLong(stats.getUnqualifiedCount());
        long qcTotal = qualified + unqualified;
        double qualifiedRate = qcTotal > 0 ? round1(qualified * 100.0 / qcTotal) : 100.0;

        double avgDeliveryDays = stats.getAvgDeliveryHours() != null ? round1(stats.getAvgDeliveryHours() / 24.0) : 0.0;

        int totalDevices = deviceSummary.getOnline() + deviceSummary.getOffline();
        double utilizationRate = totalDevices > 0 ? round1(deviceSummary.getOnline() * 100.0 / totalDevices) : 0.0;

        return List.of(
                makeMetric("平均时长", avgPrintHours + "h", "cyan"),
                makeMetric("合格率", qualifiedRate + "%", "green"),
                makeMetric("交付周期", avgDeliveryDays + "d", "purple"),
                makeMetric("利用率", utilizationRate + "%", "blue")
        );
    }

    private CoreMetricVO makeMetric(String label, String value, String color) {
        CoreMetricVO vo = new CoreMetricVO();
        vo.setLabel(label);
        vo.setValue(value);
        vo.setColor(color);
        return vo;
    }

    private List<WorkOrderVO> buildWorkOrders(List<WorkOrderRow> rows,
                                              Map<Long, Integer> deviceProcessingMinutesMap,
                                              LocalDateTime now) {
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyList();
        }
        List<WorkOrderVO> result = new ArrayList<>(rows.size());
        for (WorkOrderRow row : rows) {
            int status = row.getStatus() != null ? row.getStatus() : 3010;
            String statusText;
            int progress;
            String statusClass;

            if (status == 3010) {
                statusText = "待打印";
                progress = 10;
                statusClass = "blue";
            } else if (status == 3020) {
                progress = estimatePrintingProgress(row, deviceProcessingMinutesMap, now);
                statusText = "打印中 " + progress + "%";
                statusClass = "blue";
            } else if (status == 3030 || status == 4010) {
                statusText = "后处理中";
                progress = 60;
                statusClass = "yellow";
            } else if (status >= 5010 && status <= 5040) {
                statusText = "质检中";
                progress = 78;
                statusClass = "purple";
            } else if (status == 5050) {
                statusText = "包装中";
                progress = 90;
                statusClass = "green";
            } else if (status >= 6010) {
                statusText = "已完成";
                progress = 100;
                statusClass = "cyan";
            } else {
                statusText = "待生产";
                progress = 5;
                statusClass = "blue";
            }

            WorkOrderVO vo = new WorkOrderVO();
            vo.setId(row.getRecordNo());
            vo.setUrgent(Integer.valueOf(1).equals(row.getIsUrgent()));
            vo.setStatus(statusText);
            vo.setProgress(progress + "%");
            vo.setStatusClass(statusClass);
            vo.setProductName(row.getProductName());
            vo.setCenterName(row.getProcessingCenterName());
            result.add(vo);
        }
        return result;
    }

    private int estimatePrintingProgress(WorkOrderRow row,
                                         Map<Long, Integer> deviceProcessingMinutesMap,
                                         LocalDateTime now) {
        if (row.getPrintStartTime() == null) {
            return 35;
        }
        Integer expectedMinutes = row.getPrintDeviceId() != null
                ? deviceProcessingMinutesMap.get(row.getPrintDeviceId())
                : null;
        int totalMinutes = (expectedMinutes != null && expectedMinutes > 0)
                ? expectedMinutes
                : DEFAULT_PRINTING_TIMEOUT_MINUTES;
        long elapsedMinutes = Math.max(0, Duration.between(row.getPrintStartTime(), now).toMinutes());
        int pct = (int) Math.round(15 + (elapsedMinutes * 35.0 / totalMinutes));
        return Math.max(15, Math.min(50, pct));
    }

    private int readConfigMinutes(String key, int defaultValue) {
        try {
            String raw = queryMapper.selectSysConfigValue(key);
            if (raw != null && !raw.isBlank()) {
                int parsed = Integer.parseInt(raw.trim());
                if (parsed > 0) {
                    return parsed;
                }
            }
        } catch (Exception ignored) {
            // fallback to default
        }
        return defaultValue;
    }

    private int normalizeLimit(Integer limit) {
        if (limit == null || limit <= 0) {
            return DEFAULT_WORK_ORDER_LIMIT;
        }
        return Math.min(limit, MAX_WORK_ORDER_LIMIT);
    }

    private PeriodStatsRow safeStats(PeriodStatsRow row) {
        return row != null ? row : new PeriodStatsRow();
    }

    private long safeLong(Long val) {
        return val != null ? val : 0L;
    }

    private double calcPctChange(long curr, long prev) {
        if (prev <= 0) {
            return curr > 0 ? 100.0 : 0.0;
        }
        return round1((curr - prev) * 100.0 / prev);
    }

    private double round1(double val) {
        return BigDecimal.valueOf(val).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private record DeviceBuildResult(
            DeviceSummaryVO summary,
            List<CenterStatusVO> centers,
            Map<Long, Integer> deviceProcessingMinutesMap
    ) {
    }
}
