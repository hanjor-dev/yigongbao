package com.yigongbao.module.order.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.order.exception.InvalidReportFilterException;
import com.yigongbao.common.enums.RoleCodeEnum;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.yigongbao.module.order.dto.statistics.*;
import com.yigongbao.module.order.helper.OrderQueryHelper;
import com.yigongbao.module.order.mapper.OrderReportMapper;
import com.yigongbao.module.system.user.service.UserHospitalService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.temporal.*;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrderReportService {
    private final OrderReportMapper mapper;
    private final OrderQueryHelper helper;
    private final UserHospitalService hospitals;
    private static final String MISSING = "__missing__";
    private static final int MAX_TREND_BUCKETS = 366;
    private static final Set<ReportDimension> SOURCES = EnumSet.range(ReportDimension.hospital, ReportDimension.operatorDept);
    private static final Set<ReportDimension> STRUCTURE = EnumSet.range(ReportDimension.orderType, ReportDimension.needsPhysicalDelivery);

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Metric(Number current, Number previous, Number delta) {}
    public record Overview(LocalDateTime currentStart, LocalDateTime currentEnd, LocalDateTime previousStart,
                           LocalDateTime previousEnd, Metric orders, Metric hospitals, Metric doctors, Metric urgent, Metric urgentRate) {}
    public record Bucket(LocalDate startDate, LocalDate endDate, long count) {}
    public record Option(String key, String name) {}
    public record Distribution(String key, String name, long count, BigDecimal share) {}
    public record Group(String key, String name, long current, long previous, long delta, BigDecimal share,
                        long currentLines, long previousLines, long deltaLines) {}
    public record Page<T>(List<T> records, long total, Group summary) {}
    public record OrderRow(String id, String orderCode, String orderTime, String hospitalName, String hospitalDeptName,
                           String doctorName, Integer orderType, Integer isUrgent) {}

    private record Context(LambdaQueryWrapper<OrderMainEntity> scope, ReportSlice current, ReportSlice previous) {}

    private Context context(OrderReportQuery q, ReportDimension dimension) {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
        LocalDate today = now.toLocalDate();
        LocalDate start = Objects.requireNonNullElse(q.getStartDate(), today.withDayOfMonth(1));
        LocalDate end = Objects.requireNonNullElse(q.getEndDate(), today);
        if (start.isAfter(end) || end.isAfter(today) || start.getYear() < 1000)
            throw new InvalidReportFilterException("请选择有效的下单日期范围");
        if (q.getPageNum() < 1 || q.getPageSize() < 1 || q.getPageSize() > 200)
            throw new InvalidReportFilterException("分页参数不正确");
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        LocalDateTime until = end.equals(today) ? now : end.plusDays(1).atStartOfDay();
        if (q.getCutoff() != null) {
            LocalDateTime cutoff = q.getCutoff();
            if (cutoff.isBefore(end.atStartOfDay()) || cutoff.isAfter(until))
                throw new InvalidReportFilterException("统计截止时间与所选日期不符，请重新查询");
            until = cutoff;
        }
        long offset = (q.getPageNum() - 1L) * q.getPageSize();
        ReportSlice current = new ReportSlice(start.atStartOfDay(), until, dimension, itemId(q.getProjectId()),
                itemId(q.getBodyPartId()), q.getPageSize(), offset);
        ReportSlice previous = new ReportSlice(current.start().minusDays(days), until.minusDays(days), dimension,
                current.projectId(), current.bodyPartId(), current.limit(), current.offset());
        return new Context(scope(q), current, previous);
    }

    private static String itemId(String value) {
        if (value != null && !MISSING.equals(value)) numeric(value);
        return value;
    }

    private static Long numeric(String value) {
        try { return Long.valueOf(value); }
        catch (NumberFormatException e) { throw new InvalidReportFilterException("筛选编号格式错误"); }
    }

    private LambdaQueryWrapper<OrderMainEntity> scope(OrderReportQuery q) {
        var w = new LambdaQueryWrapper<>(OrderMainEntity.class);
        Long userId = helper.getCurrentUserId();
        if (userId == null) throw new BusinessException(ErrorCodeEnum.UNAUTHORIZED);
        String role = helper.getCurrentUserRoleCode();
        if (!RoleCodeEnum.DESIGNER.getCode().equals(role) && !RoleCodeEnum.DESIGNER_MANAGER.getCode().equals(role)) {
            // 包含由系统配置授予的“其他医院”。筛选和下钻只在同一可见集合内取子集。
            helper.buildDataScopeCondition(w, userId, hospitals.getDataScopeType(userId));
        }
        w.eq(OrderMainEntity::getIsDeleted, 0)
         .and(a -> a.isNull(OrderMainEntity::getStatus).or().ne(OrderMainEntity::getStatus, 1010));
        if (!q.isIncludeTest() && !"11.2".equals(q.getBusinessType())) w.and(a -> a.isNull(OrderMainEntity::getBusinessType).or().ne(OrderMainEntity::getBusinessType, "11.2"));
        if (q.isExcludeCancelled()) w.and(a -> a.isNull(OrderMainEntity::getStatus).or().ne(OrderMainEntity::getStatus, 9010));
        filter(w, OrderMainEntity::getAreaId, q.getAreaId(), true);
        filter(w, OrderMainEntity::getOrgId, q.getOrgId(), true);
        filter(w, OrderMainEntity::getHospitalId, q.getHospitalId(), true);
        filter(w, OrderMainEntity::getHospitalDeptId, q.getHospitalDeptId(), true);
        filter(w, OrderMainEntity::getDoctorId, q.getDoctorId(), true);
        filter(w, OrderMainEntity::getOperatorDeptId, q.getOperatorDeptId(), true);
        filter(w, OrderMainEntity::getOrderType, q.getOrderType(), true);
        filter(w, OrderMainEntity::getBusinessType, q.getBusinessType(), false);
        filter(w, OrderMainEntity::getIsUrgent, q.getIsUrgent(), true);
        filter(w, OrderMainEntity::getNeedsPhysicalDelivery, q.getNeedsPhysicalDelivery(), true);
        return w;
    }

    private void filter(LambdaQueryWrapper<OrderMainEntity> w, SFunction<OrderMainEntity, ?> col, String value, boolean number) {
        if (value == null) return;
        if (MISSING.equals(value)) w.isNull(col);
        else w.eq(col, number ? numeric(value) : value);
    }

    // JDBC drivers may uppercase unquoted result aliases.
    private static Object field(Map<String,Object> row, String key) {
        if (row == null) return null;
        Object value = row.get(key);
        return value != null ? value : row.get(key.toUpperCase(Locale.ROOT));
    }

    private static long count(Map<String,Object> row, String key) {
        Object value = field(row, key);
        return value == null ? 0 : ((Number)value).longValue();
    }

    private static String str(Map<String,Object> row, String key) {
        return Objects.toString(field(row, key), null);
    }

    private static BigDecimal percent(long value, long total) {
        return total == 0 ? null : BigDecimal.valueOf(value).movePointRight(2)
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }

    private static Metric metric(Map<String,Object> current, Map<String,Object> previous, String name) {
        long a = count(current, name), b = count(previous, name);
        return new Metric(a, b, a-b);
    }

    public Overview overview(OrderReportQuery q) {
        var c = context(q, null);
        var a = mapper.overview(c.scope, c.current);
        var b = mapper.overview(c.scope, c.previous);
        var rate = percent(count(a,"urgent"),count(a,"orders"));
        var prevRate = percent(count(b,"urgent"),count(b,"orders"));
        return new Overview(c.current.start(), c.current.end(), c.previous.start(), c.previous.end(),
                metric(a,b,"orders"), metric(a,b,"hospitals"), metric(a,b,"doctors"), metric(a,b,"urgent"),
                new Metric(rate,prevRate,rate == null || prevRate == null ? null : rate.subtract(prevRate)));
    }

    public Map<String,List<Bucket>> trend(OrderReportQuery q) {
        var c = context(q, null);
        checkBucketCount(c.current, q.getGranularity());
        checkBucketCount(c.previous, q.getGranularity());
        return Map.of("current", buckets(c.scope,c.current,q.getGranularity()),
                "previous", buckets(c.scope,c.previous,q.getGranularity()));
    }

    private static void checkBucketCount(ReportSlice slice, String grain) {
        LocalDate first = slice.start().toLocalDate();
        LocalDate last = slice.end().minusNanos(1).toLocalDate();
        long intervals = switch (grain) {
            case "day" -> ChronoUnit.DAYS.between(first, last);
            case "week" -> ChronoUnit.WEEKS.between(
                    first.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
                    last.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
            case "month" -> ChronoUnit.MONTHS.between(YearMonth.from(first), YearMonth.from(last));
            default -> throw new InvalidReportFilterException("不支持的趋势粒度");
        };
        if (intervals + 1 > MAX_TREND_BUCKETS)
            throw new InvalidReportFilterException("每期趋势最多展示 366 段，请切换较粗粒度或缩短日期范围");
    }

    private List<Bucket> buckets(LambdaQueryWrapper<OrderMainEntity> scope, ReportSlice slice, String grain) {
        Map<LocalDate,Long> counts = new HashMap<>();
        for (var row : mapper.daily(scope,slice)) counts.put(LocalDate.parse(str(row,"orderDay")),count(row,"amount"));
        LocalDate last = slice.end().minusNanos(1).toLocalDate();
        List<Bucket> result = new ArrayList<>();
        for (LocalDate start = slice.start().toLocalDate(); !start.isAfter(last);) {
            LocalDate end = switch (grain) {
                case "day" -> start;
                case "week" -> start.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
                case "month" -> start.with(TemporalAdjusters.lastDayOfMonth());
                default -> throw new InvalidReportFilterException("不支持的趋势粒度");
            };
            if (end.isAfter(last)) end = last;
            long total = 0;
            for (LocalDate day=start; !day.isAfter(end); day=day.plusDays(1)) total += counts.getOrDefault(day,0L);
            result.add(new Bucket(start,end,total));
            start = end.plusDays(1);
        }
        return result;
    }

    private ReportDimension dimension(OrderReportQuery q, Set<ReportDimension> allowed, ReportDimension fallback) {
        ReportDimension d = fallback;
        if (q.getDimension() != null) {
            try { d = ReportDimension.valueOf(q.getDimension()); }
            catch (IllegalArgumentException e) { throw new InvalidReportFilterException("不支持的统计维度"); }
        }
        if (!allowed.contains(d)) throw new InvalidReportFilterException("不支持的统计维度");
        return d;
    }

    public Page<Group> sources(OrderReportQuery q) {
        return grouped(q,dimension(q,SOURCES,ReportDimension.hospital));
    }

    public Page<Group> items(OrderReportQuery q) {
        return grouped(q,dimension(q,EnumSet.of(ReportDimension.project,ReportDimension.bodyPart),ReportDimension.project));
    }

    private String name(ReportDimension d, String key, Map<String,Object> row) {
        if (MISSING.equals(key)) return "未登记";
        String label = switch (d) {
            case orderType -> helper.getOrderTypeName(Integer.valueOf(key));
            case needsPhysicalDelivery -> helper.getNeedsPhysicalDeliveryName(Integer.valueOf(key));
            case businessType -> helper.getDictName(key);
            case isUrgent -> switch (key) {case "0" -> "普通"; case "1" -> "急单"; default -> key;};
            default -> str(row,"name");
        };
        return label == null || label.isBlank() ? key : label;
    }

    private Map<String,Map<String,Object>> indexed(List<Map<String,Object>> rows) {
        Map<String,Map<String,Object>> result = new TreeMap<>();
        for (var row : rows) result.put(Objects.toString(field(row,"groupKey"),MISSING),row);
        return result;
    }

    private Group group(String key,String name,Map<String,Object> a, Map<String,Object> b,long total) {
        long current = count(a,"amount"), previous = count(b,"amount");
        long lines = count(a,"lineCount"), previousLines = count(b,"lineCount");
        return new Group(key,name,current,previous,current-previous,percent(current,total),lines,previousLines,lines-previousLines);
    }

    private Page<Group> grouped(OrderReportQuery q, ReportDimension d) {
        var c = context(q,d);
        var current = indexed(mapper.groups(c.scope,c.current));
        var previous = indexed(mapper.groups(c.scope,c.previous));
        var keys = new TreeSet<>(current.keySet());
        keys.addAll(previous.keySet());
        long total = count(mapper.overview(c.scope,c.current),"orders");
        List<Group> rows = new ArrayList<>();
        for (var key : keys) rows.add(group(key,name(d,key,current.getOrDefault(key,previous.get(key))),
                current.get(key),previous.get(key),total));
        Comparator<Group> sort = switch(q.getSortBy()) {
            case "current" -> Comparator.comparingLong(Group::current);
            case "previous" -> Comparator.comparingLong(Group::previous);
            case "delta" -> Comparator.comparingLong(Group::delta);
            default -> throw new InvalidReportFilterException("不支持的排序字段");
        };
        if ("desc".equals(q.getSortOrder())) sort = sort.reversed();
        else if (!"asc".equals(q.getSortOrder())) throw new InvalidReportFilterException("不支持的排序方向");
        rows.sort(sort.thenComparing(Group::key));
        Group summary = d.isItem() ? group("", "合计",mapper.itemSummary(c.scope,c.current),mapper.itemSummary(c.scope,c.previous),total) : null;
        int from = (int)Math.min(c.current.offset(),rows.size());
        return new Page<>(rows.subList(from,(int)Math.min((long)from+c.current.limit(),rows.size())),rows.size(),summary);
    }

    public Map<String,List<Distribution>> structure(OrderReportQuery q) {
        Map<String,List<Distribution>> result = new LinkedHashMap<>();
        var c = context(q,null);
        for (var d : STRUCTURE) {
            var slice = withDimension(c.current,d);
            var rows = indexed(mapper.groups(c.scope,slice));
            long total = rows.values().stream().mapToLong(r -> count(r,"amount")).sum();
            result.put(d.name(),rows.entrySet().stream().map(entry -> {
                long n = count(entry.getValue(),"amount");
                return new Distribution(entry.getKey(),name(d,entry.getKey(),entry.getValue()),n,percent(n,total));
            }).toList());
        }
        return result;
    }

    private ReportSlice withDimension(ReportSlice s, ReportDimension d) {
        return new ReportSlice(s.start(),s.end(),d,s.projectId(),s.bodyPartId(),s.limit(),s.offset());
    }

    public List<Option> options(OrderReportQuery q) {
        var d = dimension(q,EnumSet.allOf(ReportDimension.class),ReportDimension.hospital);
        var c = context(q,d);
        var rows = indexed(mapper.groups(c.scope,c.previous));
        rows.putAll(indexed(mapper.groups(c.scope,c.current)));
        return rows.entrySet().stream().map(r -> new Option(r.getKey(),name(d,r.getKey(),r.getValue())))
                .sorted(Comparator.comparing(Option::name).thenComparing(Option::key)).toList();
    }

    private static Integer integer(Map<String,Object> row, String key) {
        Object value = field(row,key);
        if (value instanceof Boolean b) return b ? 1 : 0;
        return value == null ? null : ((Number)value).intValue();
    }

    private static String displayOrderCode(Map<String,Object> row) {
        String value = str(row, "orderCode");
        if (value == null || value.isBlank()) throw new BusinessException("该订单缺少展示编号");
        return value;
    }

    public Page<OrderRow> orders(OrderReportQuery q) {
        var c = context(q,null);
        var s = switch (q.getPeriod()) {
            case "current" -> c.current;
            case "previous" -> c.previous;
            default -> throw new InvalidReportFilterException("不支持的明细周期");
        };
        var rows = mapper.orders(c.scope,s).stream().map(r -> new OrderRow(str(r,"id"),displayOrderCode(r),
                str(r,"orderTime"),str(r,"hospitalName"),str(r,"hospitalDeptName"),str(r,"doctorName"),
                integer(r,"orderType"),integer(r,"isUrgent"))).toList();
        return new Page<>(rows,count(mapper.overview(c.scope,s),"orders"),null);
    }
}
