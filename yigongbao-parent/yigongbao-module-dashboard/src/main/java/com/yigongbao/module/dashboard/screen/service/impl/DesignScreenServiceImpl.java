package com.yigongbao.module.dashboard.screen.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.dashboard.screen.dto.DesignScreenDTO;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenNoticeEntity;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenScheduleEntity;
import com.yigongbao.module.dashboard.screen.entity.DesignScreenVideoEntity;
import com.yigongbao.module.dashboard.screen.enums.PressureLevelEnum;
import com.yigongbao.module.dashboard.screen.enums.ScreenNoticeCategoryEnum;
import com.yigongbao.module.dashboard.screen.mapper.*;
import com.yigongbao.module.dashboard.screen.service.IDesignScreenService;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenAdminVO;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenContentVO;
import com.yigongbao.module.dashboard.screen.vo.DesignScreenOverviewVO;
import com.yigongbao.module.system.config.entity.ConfigEntity;
import com.yigongbao.module.system.config.mapper.ConfigMapper;
import com.yigongbao.module.system.dict.entity.DictEntity;
import com.yigongbao.module.system.dict.mapper.DictMapper;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 设计大屏展示端服务实现（聚合统计、在线心跳、运行参数）
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DesignScreenServiceImpl implements IDesignScreenService {

    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final String ROLE_DESIGNER = "designer";
    private static final String ONLINE_KEY_PREFIX = "design:screen:online:user:";

    private static final BigDecimal DEFAULT_WARN_RATIO = new BigDecimal("0.8");
    private static final BigDecimal DEFAULT_ESTIMATED_HOURS = new BigDecimal("24");
    private static final int DEFAULT_ONLINE_TTL_SECONDS = 600;
    private static final int DEFAULT_REFRESH_INTERVAL_SECONDS = 30;

    private final DesignScreenQueryMapper queryMapper;
    private final DesignScreenScheduleMapper scheduleMapper;
    private final DesignScreenNoticeMapper noticeMapper;
    private final DesignScreenVideoMapper videoMapper;
    private final UserMapper userMapper;
    private final DictMapper dictMapper;
    private final ConfigMapper configMapper;
    private final StringRedisTemplate stringRedisTemplate;

    @Override
    public DesignScreenOverviewVO getOverview(DesignScreenDTO.OverviewQuery query) {
        DesignScreenDTO.OverviewQuery req = query != null ? query : new DesignScreenDTO.OverviewQuery();
        int priorityLimit = clamp(req.getPriorityLimit(), 30, 1, 100);
        int pressureChartLimit = clamp(req.getPressureChartLimit(), 8, 1, 20);

        LocalDateTime now = LocalDateTime.now();
        DesignScreenAdminVO.Config config = getConfig();
        BigDecimal warnRatio = config.getOverdueWarnRatio() != null ? config.getOverdueWarnRatio() : DEFAULT_WARN_RATIO;
        BigDecimal defaultEstimatedHours = config.getDefaultEstimatedHours() != null ? config.getDefaultEstimatedHours() : DEFAULT_ESTIMATED_HOURS;

        // 1. 查询有效设计师及在线状态
        LambdaQueryWrapper<UserEntity> userWrapper = new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getRoleCode, ROLE_DESIGNER)
                .eq(UserEntity::getStatus, 1)
                .orderByAsc(UserEntity::getId);
        if (req.getDeptId() != null) {
            userWrapper.eq(UserEntity::getDeptId, req.getDeptId());
        }
        List<UserEntity> designers = userMapper.selectList(userWrapper);
        List<Long> designerIds = designers.stream().map(UserEntity::getId).toList();
        Set<Long> onlineDesignerIds = getOnlineUserIds(designerIds);
        Map<String, String> specialtyDictMap = loadSpecialtyDictMap();

        // 2. 单次查询活跃设计链路订单（1020/2010/2020）
        List<DesignScreenQueryMapper.ActiveOrderMetricRow> activeOrders = queryMapper.selectActiveDesignPipelineOrders();
        if (activeOrders == null) {
            activeOrders = Collections.emptyList();
        }

        // 3. 聚合主状态、设计师任务、优先级队列
        long pendingAuditCount = 0;
        double maxAuditWaitHours = 0.0;
        long pendingDesignCount = 0;
        double totalPendingDesignWaitHours = 0.0;
        long designingCount = 0;
        long activeUrgentCount = 0;

        Map<Long, DesignerAccumulator> accMap = new HashMap<>();
        for (UserEntity d : designers) {
            accMap.put(d.getId(), new DesignerAccumulator());
        }

        List<DesignScreenOverviewVO.PriorityOrderVO> priorityOrders = new ArrayList<>();
        int rank = 0;

        for (DesignScreenQueryMapper.ActiveOrderMetricRow row : activeOrders) {
            int status = row.getStatus() != null ? row.getStatus() : 0;
            int isUrgent = row.getIsUrgent() != null ? row.getIsUrgent() : 0;
            if (isUrgent == 1) {
                activeUrgentCount++;
            }

            BigDecimal effectiveHours = resolveEstimatedHours(row.getTotalEstimatedHours(), defaultEstimatedHours);
            BigDecimal elapsedHours = BigDecimal.ZERO;
            boolean isOverdue = false;

            if (status == FlowStatusEnum.PENDING_DATA_AUDIT.getValue()) {
                pendingAuditCount++;
                double wait = calcElapsedHours(row.getCreateTime(), now);
                if (wait > maxAuditWaitHours) {
                    maxAuditWaitHours = wait;
                }
                elapsedHours = scale1(wait);
            } else if (status == FlowStatusEnum.PENDING_DESIGN.getValue()) {
                pendingDesignCount++;
                LocalDateTime waitBase = row.getDesignAuditTime() != null ? row.getDesignAuditTime() : row.getCreateTime();
                double wait = calcElapsedHours(waitBase, now);
                totalPendingDesignWaitHours += wait;
                elapsedHours = scale1(wait);

                if (row.getDesignerId() != null && accMap.containsKey(row.getDesignerId())) {
                    DesignerAccumulator acc = accMap.get(row.getDesignerId());
                    acc.pendingDesignCount++;
                    if (isUrgent == 1) {
                        acc.urgentCount++;
                    }
                    acc.totalPendingHours = acc.totalPendingHours.add(effectiveHours);
                    acc.totalPoints += row.getTotalPoints() != null ? row.getTotalPoints() : 0;
                }
            } else if (status == FlowStatusEnum.DESIGN_IN_PROGRESS.getValue()) {
                designingCount++;
                LocalDateTime startBase = row.getDesignStartTime() != null
                        ? row.getDesignStartTime()
                        : (row.getDesignAuditTime() != null ? row.getDesignAuditTime() : row.getCreateTime());
                double elapsed = calcElapsedHours(startBase, now);
                elapsedHours = scale1(elapsed);
                isOverdue = isDesignOverdue(effectiveHours, elapsed, warnRatio, row.getExpectedDeliveryDate(), now);

                if (row.getDesignerId() != null && accMap.containsKey(row.getDesignerId())) {
                    DesignerAccumulator acc = accMap.get(row.getDesignerId());
                    acc.designingCount++;
                    if (isOverdue) {
                        acc.overdueWarningCount++;
                    }
                    if (isUrgent == 1) {
                        acc.urgentCount++;
                    }
                    acc.totalPendingHours = acc.totalPendingHours.add(effectiveHours);
                    acc.totalPoints += row.getTotalPoints() != null ? row.getTotalPoints() : 0;
                }
            }

            if (priorityOrders.size() < priorityLimit) {
                rank++;
                FlowStatusEnum statusEnum = FlowStatusEnum.getByValue(status);
                priorityOrders.add(DesignScreenOverviewVO.PriorityOrderVO.builder()
                        .priorityRank(rank)
                        .orderId(row.getOrderId())
                        .orderCode(row.getOrderCode())
                        .publicOrderCode(row.getPublicOrderCode())
                        .patientName(row.getPatientName())
                        .designerId(row.getDesignerId())
                        .designerName(row.getDesignerName() != null && !row.getDesignerName().isBlank()
                                ? row.getDesignerName() : "待分配")
                        .itemCount(row.getItemCount() != null ? row.getItemCount() : 0)
                        .isUrgent(isUrgent)
                        .status(status)
                        .statusName(statusEnum != null ? statusEnum.getName() : String.valueOf(status))
                        .createTime(row.getCreateTime() != null ? row.getCreateTime().format(DATETIME_FMT) : null)
                        .estimatedHours(effectiveHours.setScale(1, RoundingMode.HALF_UP))
                        .elapsedHours(elapsedHours)
                        .isOverdue(isOverdue)
                        .build());
            }
        }

        // 4. 待生产与较昨日对比
        long pendingDownloadCount = queryMapper.countPendingDownloadOrders();
        long pendingPrintCount = queryMapper.countPendingPrintOrders();
        long pendingProductionCount = pendingDownloadCount + pendingPrintCount;
        long yesterdayDesigningCount = queryMapper.countDesigningAtSnapshot(now.minusDays(1));
        long designingDiffYesterday = designingCount - yesterdayDesigningCount;

        BigDecimal avgPendingDesignWaitHours = pendingDesignCount > 0
                ? scale1(totalPendingDesignWaitHours / pendingDesignCount)
                : BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP);

        DesignScreenOverviewVO.MainStatsVO mainStats = DesignScreenOverviewVO.MainStatsVO.builder()
                .pendingAuditCount(pendingAuditCount)
                .maxPendingAuditWaitHours(scale1(maxAuditWaitHours))
                .pendingDesignCount(pendingDesignCount)
                .avgPendingDesignWaitHours(avgPendingDesignWaitHours)
                .designingCount(designingCount)
                .designingDiffYesterday(designingDiffYesterday)
                .pendingProductionCount(pendingProductionCount)
                .pendingDownloadCount(pendingDownloadCount)
                .pendingPrintCount(pendingPrintCount)
                .build();

        // 5. 今日新增 / 加急 / 常规
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        LocalDateTime tomorrowStart = todayStart.plusDays(1);
        long todayNewCount = queryMapper.countNewOrdersBetween(todayStart, tomorrowStart);
        long todayUrgentCount = queryMapper.countUrgentOrdersBetween(todayStart, tomorrowStart);
        long todayNormalCount = Math.max(0L, todayNewCount - todayUrgentCount);

        DesignScreenOverviewVO.TodayStatsVO todayStats = DesignScreenOverviewVO.TodayStatsVO.builder()
                .todayNewCount(todayNewCount)
                .todayUrgentCount(todayUrgentCount)
                .todayNormalCount(todayNormalCount)
                .activeUrgentCount(activeUrgentCount)
                .build();

        // 6. 组装设计师负载列表并按压力排序
        List<DesignScreenOverviewVO.DesignerTaskVO> designerTasks = new ArrayList<>();
        int totalOverdueWarningCount = 0;

        for (UserEntity d : designers) {
            DesignerAccumulator acc = accMap.get(d.getId());
            totalOverdueWarningCount += acc.overdueWarningCount;
            PressureLevelEnum level = PressureLevelEnum.fromHoursAndOverdue(
                    acc.totalPendingHours.doubleValue(), acc.overdueWarningCount);
            designerTasks.add(DesignScreenOverviewVO.DesignerTaskVO.builder()
                    .designerId(d.getId())
                    .designerName(d.getRealName())
                    .specialtyNames(translateSpecialty(d.getSpecialty(), specialtyDictMap))
                    .avatar(d.getAvatar())
                    .online(onlineDesignerIds.contains(d.getId()))
                    .designingCount(acc.designingCount)
                    .pendingDesignCount(acc.pendingDesignCount)
                    .overdueWarningCount(acc.overdueWarningCount)
                    .urgentCount(acc.urgentCount)
                    .totalPendingHours(acc.totalPendingHours.setScale(2, RoundingMode.HALF_UP))
                    .totalPoints(acc.totalPoints)
                    .pressureLevel(level.getCode())
                    .build());
        }

        designerTasks.sort(Comparator
                .comparingInt(DesignScreenOverviewVO.DesignerTaskVO::getOverdueWarningCount).reversed()
                .thenComparing(DesignScreenOverviewVO.DesignerTaskVO::getTotalPendingHours, Comparator.reverseOrder())
                .thenComparingInt(t -> -(t.getDesigningCount() + t.getPendingDesignCount()))
                .thenComparingLong(DesignScreenOverviewVO.DesignerTaskVO::getDesignerId));

        DesignScreenOverviewVO.OnlineStatsVO onlineStats = DesignScreenOverviewVO.OnlineStatsVO.builder()
                .onlineCount(onlineDesignerIds.size())
                .totalCount(designers.size())
                .totalOverdueWarningCount(totalOverdueWarningCount)
                .build();

        // 7. 构建压力柱状图（Top N）
        List<DesignScreenOverviewVO.DesignerTaskVO> chartSlice = designerTasks.stream()
                .limit(pressureChartLimit)
                .toList();
        String highestPressureDesigner = chartSlice.isEmpty() ? null : chartSlice.get(0).getDesignerName();

        List<String> xAxis = new ArrayList<>();
        List<Integer> designingData = new ArrayList<>();
        List<Integer> pendingData = new ArrayList<>();
        List<Integer> overdueData = new ArrayList<>();
        List<Integer> totalCounts = new ArrayList<>();
        List<BigDecimal> pendingHours = new ArrayList<>();
        List<Integer> points = new ArrayList<>();

        for (DesignScreenOverviewVO.DesignerTaskVO t : chartSlice) {
            xAxis.add(t.getDesignerName());
            designingData.add(t.getDesigningCount());
            pendingData.add(t.getPendingDesignCount());
            overdueData.add(t.getOverdueWarningCount());
            totalCounts.add(t.getDesigningCount() + t.getPendingDesignCount());
            pendingHours.add(t.getTotalPendingHours());
            points.add(t.getTotalPoints());
        }

        DesignScreenOverviewVO.PressureChartVO pressureChart = DesignScreenOverviewVO.PressureChartVO.builder()
                .highestPressureDesignerName(highestPressureDesigner)
                .xAxis(xAxis)
                .series(List.of(
                        DesignScreenOverviewVO.SeriesItemVO.builder().name("设计中").data(designingData).build(),
                        DesignScreenOverviewVO.SeriesItemVO.builder().name("待设计").data(pendingData).build(),
                        DesignScreenOverviewVO.SeriesItemVO.builder().name("延期预警").data(overdueData).build()
                ))
                .totalCounts(totalCounts)
                .pendingHours(pendingHours)
                .points(points)
                .build();

        // 8. 本月项目分类统计（模型 / 导板 / 假体 / 支辅具）
        LocalDate firstDayOfMonth = LocalDate.now().withDayOfMonth(1);
        List<DesignScreenOverviewVO.ProjectCategoryVO> projectCategories = buildMonthlyProjectCategories(
                firstDayOfMonth.atStartOfDay(),
                firstDayOfMonth.plusMonths(1).atStartOfDay());

        return DesignScreenOverviewVO.builder()
                .serverTime(now.format(DATETIME_FMT))
                .refreshIntervalSeconds(config.getRefreshIntervalSeconds())
                .mainStats(mainStats)
                .todayStats(todayStats)
                .onlineStats(onlineStats)
                .designerTasks(designerTasks)
                .pressureChart(pressureChart)
                .priorityOrders(priorityOrders)
                .projectCategories(projectCategories)
                .build();
    }

    private List<DesignScreenOverviewVO.ProjectCategoryVO> buildMonthlyProjectCategories(LocalDateTime monthStart,
                                                                                         LocalDateTime monthEnd) {
        List<DesignScreenQueryMapper.CategoryCountRow> rows = queryMapper.selectProjectCategoryCounts(monthStart, monthEnd);
        long model = 0L;
        long guide = 0L;
        long prosthesis = 0L;
        long brace = 0L;
        if (rows != null) {
            for (DesignScreenQueryMapper.CategoryCountRow row : rows) {
                long cnt = row.getItemCount() != null ? row.getItemCount() : 0L;
                String code = row.getCategoryCode() != null ? row.getCategoryCode().trim() : "";
                if ("13.1".equals(code)) {
                    model += cnt;
                } else if ("13.2".equals(code)) {
                    guide += cnt;
                } else if ("13.3".equals(code) || "13.6".equals(code)) {
                    prosthesis += cnt;
                } else {
                    brace += cnt;
                }
            }
        }
        long total = model + guide + prosthesis + brace;
        return List.of(
                makeCategoryVO("model", "模型", model, total),
                makeCategoryVO("guide", "导板", guide, total),
                makeCategoryVO("prosthesis", "假体", prosthesis, total),
                makeCategoryVO("brace", "支辅具", brace, total)
        );
    }

    private DesignScreenOverviewVO.ProjectCategoryVO makeCategoryVO(String key, String name, long count, long total) {
        int pct = total > 0 ? (int) Math.round(count * 100.0 / total) : 0;
        return DesignScreenOverviewVO.ProjectCategoryVO.builder()
                .key(key)
                .name(name)
                .count(count)
                .sharePct(pct)
                .build();
    }

    @Override
    public DesignScreenContentVO getContent(DesignScreenDTO.ContentQuery query) {
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();

        List<DesignScreenScheduleEntity> scheduleEntities = scheduleMapper.selectList(
                new LambdaQueryWrapper<DesignScreenScheduleEntity>()
                        .eq(DesignScreenScheduleEntity::getStatus, 1)
                        .and(w -> w.isNull(DesignScreenScheduleEntity::getScheduleDate)
                                .or().eq(DesignScreenScheduleEntity::getScheduleDate, today))
                        .orderByAsc(DesignScreenScheduleEntity::getSortOrder)
                        .orderByAsc(DesignScreenScheduleEntity::getScheduleTime)
                        .orderByAsc(DesignScreenScheduleEntity::getId));

        List<DesignScreenContentVO.ScreenScheduleVO> deptSchedules = scheduleEntities.stream()
                .map(s -> {
                    String st = normalizeTaskStatus(s.getTaskStatus());
                    return DesignScreenContentVO.ScreenScheduleVO.builder()
                            .id(s.getId())
                            .time(s.getScheduleTime())
                            .dept(s.getDeptName())
                            .task(s.getTaskContent())
                            .status(st)
                            .statusName(taskStatusLabel(st))
                            .build();
                })
                .toList();

        List<DesignScreenNoticeEntity> noticeEntities = noticeMapper.selectList(
                new LambdaQueryWrapper<DesignScreenNoticeEntity>()
                        .eq(DesignScreenNoticeEntity::getStatus, 1)
                        .and(w -> w.isNull(DesignScreenNoticeEntity::getStartTime)
                                .or().le(DesignScreenNoticeEntity::getStartTime, now))
                        .and(w -> w.isNull(DesignScreenNoticeEntity::getEndTime)
                                .or().ge(DesignScreenNoticeEntity::getEndTime, now))
                        .orderByDesc(DesignScreenNoticeEntity::getIsTop)
                        .orderByAsc(DesignScreenNoticeEntity::getSortOrder)
                        .orderByDesc(DesignScreenNoticeEntity::getCreateTime));

        List<DesignScreenContentVO.ScreenNoticeVO> notices = noticeEntities.stream()
                .map(n -> DesignScreenContentVO.ScreenNoticeVO.builder()
                        .id(n.getId())
                        .category(n.getCategory())
                        .categoryName(ScreenNoticeCategoryEnum.getLabelByCode(n.getCategory()))
                        .title(n.getTitle())
                        .content(n.getContent())
                        .isTop(n.getIsTop())
                        .publishDate(n.getCreateTime() != null ? n.getCreateTime().format(DATE_FMT) : null)
                        .build())
                .toList();

        List<DesignScreenVideoEntity> videoEntities = videoMapper.selectList(
                new LambdaQueryWrapper<DesignScreenVideoEntity>()
                        .eq(DesignScreenVideoEntity::getStatus, 1)
                        .orderByAsc(DesignScreenVideoEntity::getSortOrder)
                        .orderByAsc(DesignScreenVideoEntity::getId));

        List<DesignScreenContentVO.ScreenVideoVO> videos = videoEntities.stream()
                .map(v -> DesignScreenContentVO.ScreenVideoVO.builder()
                        .id(v.getId())
                        .title(v.getTitle())
                        .description(v.getDescription())
                        .sourceType(v.getSourceType())
                        .videoUrl(v.getVideoUrl())
                        .coverUrl(v.getCoverUrl())
                        .durationSeconds(v.getDurationSeconds())
                        .sortOrder(v.getSortOrder())
                        .build())
                .toList();

        return DesignScreenContentVO.builder()
                .deptSchedules(deptSchedules)
                .notices(notices)
                .videos(videos)
                .build();
    }

    private String normalizeTaskStatus(String raw) {
        if ("done".equalsIgnoreCase(raw)) {
            return "done";
        }
        if ("doing".equalsIgnoreCase(raw)) {
            return "doing";
        }
        return "todo";
    }

    private String taskStatusLabel(String status) {
        return switch (status) {
            case "done" -> "已完成";
            case "doing" -> "进行中";
            default -> "待开始";
        };
    }

    @Override
    public void heartbeat(Long userId) {
        if (userId == null) {
            return;
        }
        try {
            int ttlSeconds = Optional.ofNullable(getConfig().getOnlineTtlSeconds()).orElse(DEFAULT_ONLINE_TTL_SECONDS);
            stringRedisTemplate.opsForValue().set(
                    ONLINE_KEY_PREFIX + userId,
                    String.valueOf(System.currentTimeMillis()),
                    Duration.ofSeconds(Math.max(ttlSeconds, 60)));
        } catch (Exception e) {
            log.warn("刷新用户在线心跳失败: userId={}", userId, e);
        }
    }

    @Override
    public void markOffline(Long userId) {
        if (userId == null) {
            return;
        }
        try {
            stringRedisTemplate.delete(ONLINE_KEY_PREFIX + userId);
        } catch (Exception e) {
            log.warn("清除用户在线状态失败: userId={}", userId, e);
        }
    }

    @Override
    public DesignScreenAdminVO.Config getConfig() {
        List<ConfigEntity> entities = configMapper.selectList(new LambdaQueryWrapper<ConfigEntity>()
                .in(ConfigEntity::getConfigKey, List.of(
                        KEY_OVERDUE_WARN_RATIO,
                        KEY_DEFAULT_ESTIMATED_HOURS,
                        KEY_ONLINE_TTL_SECONDS,
                        KEY_REFRESH_INTERVAL_SECONDS,
                        KEY_PRODUCTION_DEFAULT_TIME_RANGE,
                        KEY_PRODUCTION_AUTO_SWITCH_ENABLED,
                        KEY_PRODUCTION_AUTO_SWITCH_INTERVAL_SECONDS))
                .eq(ConfigEntity::getStatus, 1));

        Map<String, String> valueMap = entities == null ? Collections.emptyMap() : entities.stream()
                .filter(e -> e.getConfigKey() != null && e.getConfigValue() != null)
                .collect(Collectors.toMap(ConfigEntity::getConfigKey, ConfigEntity::getConfigValue, (a, b) -> b));

        String prodRange = normalizeProductionTimeRange(valueMap.get(KEY_PRODUCTION_DEFAULT_TIME_RANGE));
        boolean prodAutoSwitch = "1".equals(valueMap.get(KEY_PRODUCTION_AUTO_SWITCH_ENABLED))
                || "true".equalsIgnoreCase(valueMap.get(KEY_PRODUCTION_AUTO_SWITCH_ENABLED));
        int prodSwitchInterval = parseInt(valueMap.get(KEY_PRODUCTION_AUTO_SWITCH_INTERVAL_SECONDS), DEFAULT_REFRESH_INTERVAL_SECONDS);

        return DesignScreenAdminVO.Config.builder()
                .overdueWarnRatio(parseDecimal(valueMap.get(KEY_OVERDUE_WARN_RATIO), DEFAULT_WARN_RATIO))
                .defaultEstimatedHours(parseDecimal(valueMap.get(KEY_DEFAULT_ESTIMATED_HOURS), DEFAULT_ESTIMATED_HOURS))
                .onlineTtlSeconds(parseInt(valueMap.get(KEY_ONLINE_TTL_SECONDS), DEFAULT_ONLINE_TTL_SECONDS))
                .refreshIntervalSeconds(parseInt(valueMap.get(KEY_REFRESH_INTERVAL_SECONDS), DEFAULT_REFRESH_INTERVAL_SECONDS))
                .productionDefaultTimeRange(prodRange)
                .productionAutoSwitchEnabled(prodAutoSwitch)
                .productionAutoSwitchIntervalSeconds(Math.max(5, Math.min(3600, prodSwitchInterval)))
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DesignScreenAdminVO.Config updateConfig(DesignScreenDTO.ConfigUpdate dto) {
        if (dto == null) {
            return getConfig();
        }
        if (dto.getOverdueWarnRatio() != null) {
            upsertConfig(KEY_OVERDUE_WARN_RATIO, "设计大屏延期预警耗时比例",
                    dto.getOverdueWarnRatio().stripTrailingZeros().toPlainString(),
                    "0.8=达到80%预计设计耗时即预警，1.0=超过100%预警", 1);
        }
        if (dto.getDefaultEstimatedHours() != null) {
            upsertConfig(KEY_DEFAULT_ESTIMATED_HOURS, "项目未配耗时时的默认兜底小时",
                    dto.getDefaultEstimatedHours().stripTrailingZeros().toPlainString(),
                    "订单明细未配置预计耗时时的默认阈值（小时），0表示不预警", 2);
        }
        if (dto.getOnlineTtlSeconds() != null) {
            upsertConfig(KEY_ONLINE_TTL_SECONDS, "设计师在线状态判定时长(秒)",
                    String.valueOf(dto.getOnlineTtlSeconds()),
                    "Redis活跃心跳TTL，默认10分钟内有操作或心跳视为在线", 3);
        }
        if (dto.getRefreshIntervalSeconds() != null) {
            upsertConfig(KEY_REFRESH_INTERVAL_SECONDS, "大屏实时数据刷新间隔(秒)",
                    String.valueOf(dto.getRefreshIntervalSeconds()),
                    "前端大屏轮询实时数据接口的默认间隔", 4);
        }
        if (dto.getProductionDefaultTimeRange() != null) {
            upsertConfig(KEY_PRODUCTION_DEFAULT_TIME_RANGE, "生产大屏默认统计维度",
                    normalizeProductionTimeRange(dto.getProductionDefaultTimeRange()),
                    "生产大屏默认查询维度：today=今日，week=本周，month=本月，year=本年", 7);
        }
        if (dto.getProductionAutoSwitchEnabled() != null) {
            upsertConfig(KEY_PRODUCTION_AUTO_SWITCH_ENABLED, "生产大屏自动切换维度开关",
                    Boolean.TRUE.equals(dto.getProductionAutoSwitchEnabled()) ? "1" : "0",
                    "是否开启生产大屏自动轮播切换今日/本周/本月/本年：0=关闭，1=开启", 8);
        }
        if (dto.getProductionAutoSwitchIntervalSeconds() != null) {
            int sec = Math.max(5, Math.min(3600, dto.getProductionAutoSwitchIntervalSeconds()));
            upsertConfig(KEY_PRODUCTION_AUTO_SWITCH_INTERVAL_SECONDS, "生产大屏自动切换间隔(秒)",
                    String.valueOf(sec),
                    "开启自动切换后每隔多少秒切换到下一个统计维度", 9);
        }
        return getConfig();
    }

    private String normalizeProductionTimeRange(String raw) {
        if (raw == null) {
            return "today";
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "week" -> "week";
            case "month" -> "month";
            case "year" -> "year";
            default -> "today";
        };
    }

    private Set<Long> getOnlineUserIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Collections.emptySet();
        }
        List<Long> idList = new ArrayList<>(userIds);
        List<String> keys = idList.stream().map(id -> ONLINE_KEY_PREFIX + id).toList();
        try {
            List<String> values = stringRedisTemplate.opsForValue().multiGet(keys);
            if (values == null || values.isEmpty()) {
                return Collections.emptySet();
            }
            Set<Long> onlineSet = new HashSet<>();
            for (int i = 0; i < idList.size() && i < values.size(); i++) {
                if (values.get(i) != null) {
                    onlineSet.add(idList.get(i));
                }
            }
            return onlineSet;
        } catch (Exception e) {
            log.warn("批量查询设计师在线状态失败，降级返回空集合", e);
            return Collections.emptySet();
        }
    }

    private void upsertConfig(String key, String name, String value, String desc, int sort) {
        ConfigEntity existing = configMapper.selectOne(new LambdaQueryWrapper<ConfigEntity>()
                .eq(ConfigEntity::getConfigKey, key)
                .last("LIMIT 1"));
        if (existing != null) {
            existing.setConfigValue(value);
            existing.setStatus(1);
            configMapper.updateById(existing);
        } else {
            ConfigEntity entity = new ConfigEntity();
            entity.setConfigKey(key);
            entity.setConfigName(name);
            entity.setConfigValue(value);
            entity.setConfigType("number");
            entity.setConfigGroup("design_screen");
            entity.setConfigDesc(desc);
            entity.setIsSystem(1);
            entity.setIsPublic(1);
            entity.setSort(sort);
            entity.setStatus(1);
            configMapper.insert(entity);
        }
    }

    private BigDecimal resolveEstimatedHours(BigDecimal projectHours, BigDecimal defaultHours) {
        if (projectHours != null && projectHours.compareTo(BigDecimal.ZERO) > 0) {
            return projectHours;
        }
        return defaultHours != null && defaultHours.compareTo(BigDecimal.ZERO) > 0
                ? defaultHours : BigDecimal.ZERO;
    }

    private boolean isDesignOverdue(BigDecimal estimatedHours,
                                    double elapsedHours,
                                    BigDecimal warnRatio,
                                    LocalDateTime expectedDeliveryDate,
                                    LocalDateTime now) {
        if (estimatedHours != null && estimatedHours.compareTo(BigDecimal.ZERO) > 0) {
            double threshold = estimatedHours.multiply(warnRatio).doubleValue();
            if (elapsedHours >= threshold) {
                return true;
            }
        }
        return expectedDeliveryDate != null && now.isAfter(expectedDeliveryDate);
    }

    private double calcElapsedHours(LocalDateTime baseTime, LocalDateTime now) {
        if (baseTime == null || now == null) {
            return 0.0;
        }
        long minutes = Duration.between(baseTime, now).toMinutes();
        return Math.max(0L, minutes) / 60.0;
    }

    private BigDecimal scale1(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP);
    }

    private int clamp(Integer val, int defaultVal, int min, int max) {
        if (val == null) {
            return defaultVal;
        }
        return Math.max(min, Math.min(max, val));
    }

    private Map<String, String> loadSpecialtyDictMap() {
        List<DictEntity> dicts = dictMapper.selectList(new LambdaQueryWrapper<DictEntity>()
                .likeRight(DictEntity::getDictCode, "7.")
                .eq(DictEntity::getStatus, 1));
        if (dicts == null || dicts.isEmpty()) {
            return Collections.emptyMap();
        }
        return dicts.stream()
                .filter(d -> d.getDictCode() != null && d.getDictName() != null)
                .collect(Collectors.toMap(DictEntity::getDictCode, DictEntity::getDictName, (a, b) -> a));
    }

    private String translateSpecialty(String specialtyCodes, Map<String, String> dictMap) {
        if (specialtyCodes == null || specialtyCodes.isBlank()) {
            return "";
        }
        return Arrays.stream(specialtyCodes.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(code -> dictMap.getOrDefault(code, code))
                .collect(Collectors.joining("、"));
    }

    private BigDecimal parseDecimal(String raw, BigDecimal defaultVal) {
        if (raw == null || raw.isBlank()) {
            return defaultVal;
        }
        try {
            return new BigDecimal(raw.trim());
        } catch (NumberFormatException e) {
            return defaultVal;
        }
    }

    private int parseInt(String raw, int defaultVal) {
        if (raw == null || raw.isBlank()) {
            return defaultVal;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return defaultVal;
        }
    }

    private static class DesignerAccumulator {
        int designingCount = 0;
        int pendingDesignCount = 0;
        int overdueWarningCount = 0;
        int urgentCount = 0;
        BigDecimal totalPendingHours = BigDecimal.ZERO;
        int totalPoints = 0;
    }
}
