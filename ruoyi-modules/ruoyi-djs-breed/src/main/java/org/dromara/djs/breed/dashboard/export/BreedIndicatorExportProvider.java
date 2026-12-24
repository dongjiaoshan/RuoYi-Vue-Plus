package org.dromara.djs.breed.dashboard.export;

import lombok.RequiredArgsConstructor;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.breed.core.service.IAgeBucketingService;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets.Dimension;
import org.dromara.djs.breed.dashboard.domain.vo.FarmIndicatorRecordVo;
import org.dromara.djs.breed.dashboard.domain.vo.MonthlyProductionStatVo;
import org.dromara.djs.breed.dashboard.mapper.AggregateQueryMapper;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.FatteningAgeCounts;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.StructureDayRow;
import org.dromara.djs.breed.dashboard.service.IDashboardService;
import org.dromara.djs.common.export.ExportGranularity;
import org.dromara.djs.common.export.IndicatorColumn;
import org.dromara.djs.common.export.ExportPeriods;
import org.dromara.djs.common.export.ExportPeriods.Period;
import org.dromara.djs.common.export.IndicatorExportProvider;
import org.dromara.djs.common.export.IndicatorExportQuery;
import org.dromara.djs.common.export.IndicatorExportRow;
import org.dromara.djs.common.export.IndicatorValues;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * 养殖板块导出：日取日表，月取月度生产统计，年取年度指标（另并入年度配种统计，字段加 {@code breeding.} 前缀）。
 *
 * <p>看板额外指标（D-0235 / D-0236，字段加 {@code x.} 前缀）：计数按日表加总，存栏与存栏结构取期末那天，
 * 返空流月值取月表的月内去重数、年值为各月之和。</p>
 */
@Component
@RequiredArgsConstructor
public class BreedIndicatorExportProvider implements IndicatorExportProvider {

    private static final String DEFAULT_TENANT = "1001";

    private final IDashboardService dashboardService;
    private final StockStructureMapper stockStructureMapper;
    private final AggregateQueryMapper aggregateMapper;
    private final IAgeBucketingService ageBucketing;

    @Override
    public String domain() {
        return "breed";
    }

    @Override
    public String label() {
        return "养殖";
    }

    @Override
    public int order() {
        return 1;
    }

    /**
     * 后备周龄、育肥日龄、仔猪日龄分布：分档与小程序库存分布同源，育肥随后台「育肥日龄阶段配置」变化（D-0239）。
     * 配置改动后，历史日期须重算养殖日数据才会按新分档出数。
     */
    @Override
    public List<IndicatorColumn> dynamicColumns(ExportGranularity granularity) {
        List<IndicatorColumn> columns = new ArrayList<>();
        String end = granularity == ExportGranularity.DAY ? "" : "；月、年取期末那天";
        ageColumns(columns, granularity, Dimension.RESERVE_WEEKS, IAgeBucketingService.RESERVE,
            "日末后备状态母猪按出生周龄分档，分档同小程序库存分布，各档之和 = 母猪状态分布·后备" + end);
        ageColumns(columns, granularity, Dimension.FATTENING_AGE, IAgeBucketingService.FATTENING,
            "日末育肥猪按出生日龄分档，分档取后台「育肥日龄阶段配置」（同小程序库存分布，不足首段起始的并入首段），各档之和 = 期末育肥猪存栏" + end);
        ageColumns(columns, granularity, Dimension.PIGLET_AGE, IAgeBucketingService.PIGLET,
            "日末仔猪按出生日龄分档，分档同小程序库存分布，各档之和 = 期末仔猪存栏" + end);
        return columns;
    }

    private void ageColumns(List<IndicatorColumn> columns, ExportGranularity granularity, Dimension dimension,
                            String pigType, String caliber) {
        List<String> buckets = new ArrayList<>(List.of(ageBucketing.forPigType(pigType).labels()));
        buckets.add(StockStructureBuckets.UNKNOWN);
        for (String bucket : buckets) {
            String label = StockStructureBuckets.UNKNOWN.equals(bucket) ? "出生日期未知" : bucket;
            columns.add(new IndicatorColumn(dimension.label() + "·" + label, "头", null, granularity,
                "x.struct." + dimension.name() + "." + bucket, null, null, null, caliber));
        }
    }

    @Override
    public List<IndicatorExportRow> rows(IndicatorExportQuery query) {
        List<Period> periods = ExportPeriods.of(query);
        LocalDate start = periods.getFirst().start();
        LocalDate end = periods.getLast().end();
        NavigableMap<LocalDate, FarmIndicatorRecordVo> days = new TreeMap<>();
        dashboardService.listIndicatorRecords(start, end).forEach(day -> days.put(day.getStatDate(), day));
        NavigableMap<LocalDate, Map<String, Integer>> structure = structure(start, end);

        Map<LocalDate, FatteningAgeCounts> fatteningAges = new HashMap<>();
        if (query.granularity() == ExportGranularity.DAY) {
            stockStructureMapper.selectFatteningAgeCounts(currentTenant(), start, end)
                .forEach(row -> fatteningAges.put(row.statDate(), row));
        }

        List<IndicatorExportRow> rows = new ArrayList<>();
        for (Period period : periods) {
            Map<String, Object> values = switch (query.granularity()) {
                case DAY -> IndicatorValues.of(days.get(period.start()));
                case MONTH -> IndicatorValues.of(monthly(YearMonth.from(period.start())));
                case YEAR -> yearly(period.start().getYear());
            };
            // 日增重：没有一头出栏猪带断奶日期和断奶重时算不出，留空而不是 0 g/天（D-0240）。
            if (values.get("marketingGainDays") instanceof Number gainDays && gainDays.intValue() == 0) {
                values.put("avgDailyGainGrams", null);
            }
            if (query.granularity() == ExportGranularity.YEAR) {
                values.put("x.returnEmptyAbortion", yearReturnEmptyAbortion(period));
            } else if (query.granularity() == ExportGranularity.MONTH) {
                values.put("x.returnEmptyAbortion", sum(values, "returnHeatCount", "emptySowCount", "abortionCount"));
                values.put("x.weanBreedOverSeven", aggregateMapper.sumWeanMateIntervalRange(currentTenant(),
                    period.start().atStartOfDay(), period.end().plusDays(1).atStartOfDay()).get("overSevenCount"));
            }
            addExtras(values, days.subMap(period.start(), true, period.end(), true), structure.floorEntry(period.end()),
                period, query.granularity() == ExportGranularity.DAY);
            if (query.granularity() == ExportGranularity.DAY) {
                BreedDailyRatios.put(values, days.get(period.start()));
                FatteningAgeCounts counts = fatteningAges.get(period.start());
                if (counts != null) {
                    values.put("x.over365MonthEnd", counts.monthEnd());
                    values.put("x.over365Week1", counts.throughWeek1());
                    values.put("x.over365Week2", counts.throughWeek2() - counts.throughWeek1());
                    values.put("x.over365Week3", counts.throughWeek3() - counts.throughWeek2());
                    values.put("x.over365Week4", counts.throughWeek4() - counts.throughWeek3());
                }
            }
            rows.add(new IndicatorExportRow(period.label(), null, values));
        }
        return rows;
    }

    @Override
    public List<String> dataNotes(IndicatorExportQuery query) {
        return List.of(
            "存栏结构（母猪状态、胎次、怀孕天数、后备周龄、育肥与仔猪日龄）和总存栏按每天收盘的猪只记录计算，2026-07-05 之前没有记录，显示为空；月、年取期末那天。后备周龄、育肥与仔猪日龄按出生日期算，分档与小程序库存分布一致，育肥分档取后台「育肥日龄阶段配置」。",
            "满365天头数：按当天在养育肥猪快照，2026-07-05 起有数。",
            "疫苗、保健、治疗头次依赖用药登记；没有登记的日子为 0。",
            "断奶称重目前全部是默认的 5 kg（小程序断奶页按字典默认值带出，未实际称重），断奶均重、进栏均重不反映真实重量。",
            "按日导出的健仔、胎次、怀孕天数、断配间隔、分娩率等与月表用同一计算，只是区间取当天；当天没有这类业务时为空。比率不要跨日平均，月值请按月导出。",
            "饲料消耗量只含走「领用 → 饲喂」登记的饲料；未登记的配合料、精料不在其中。",
            "日增重按（出栏重 − 断奶重）÷（出栏日 − 断奶日 + 1）计算，只算带断奶日期和断奶重的出栏猪。目前出栏的猪都是系统上线前断奶的，没有断奶记录，日增重留空；系统里断奶的猪出栏后才会有数。");
    }

    private MonthlyProductionStatVo.ProductionIndicators monthly(YearMonth month) {
        MonthlyProductionStatVo stats = dashboardService.getMonthlyProductionStats(month);
        return stats == null ? null : stats.getCurrentIndicators();
    }

    private Map<String, Object> yearly(int year) {
        Map<String, Object> values = IndicatorValues.of(dashboardService.getAnnualIndicator(year));
        // 年母猪死亡率接口返回 0~1 的小数，导出与其他比率一样用百分数。
        if (values.get("mortalityRate") instanceof BigDecimal rate) {
            values.put("x.mortalityRatePercent", rate.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP));
        }
        IndicatorValues.of(dashboardService.getBreedingAnnual(year))
            .forEach((key, value) -> values.put("breeding." + key, value));
        return values;
    }

    private Integer yearReturnEmptyAbortion(Period period) {
        int total = 0;
        boolean any = false;
        for (YearMonth m = YearMonth.from(period.start()); !m.isAfter(YearMonth.from(period.end())); m = m.plusMonths(1)) {
            Integer month = sum(IndicatorValues.of(monthly(m)), "returnHeatCount", "emptySowCount", "abortionCount");
            if (month != null) {
                total += month;
                any = true;
            }
        }
        return any ? total : null;
    }

    private void addExtras(Map<String, Object> values, NavigableMap<LocalDate, FarmIndicatorRecordVo> days,
                           Map.Entry<LocalDate, Map<String, Integer>> lastStructure, Period period, boolean daily) {
        int farrowLoss = 0;
        int weakRaised = 0;
        int totalBorn = 0;
        int returnEmptyAbortion = 0;
        for (FarmIndicatorRecordVo day : days.values()) {
            farrowLoss += zero(day.getFarrowDeadBornCount()) + zero(day.getFarrowMummyBornCount())
                + zero(day.getFarrowDeformedBornCount()) + zero(day.getFarrowWeakCulledCount());
            weakRaised += zero(day.getFarrowWeakRaisedCount());
            totalBorn += zero(day.getTotalBornCount());
            returnEmptyAbortion += zero(day.getReturnHeatCount()) + zero(day.getEmptySowCount()) + zero(day.getAbortionCount());
        }
        boolean hasDays = !days.isEmpty();
        values.put("x.farrowLossTotal", hasDays ? farrowLoss : null);
        values.put("x.weakRaised", hasDays ? weakRaised : null);
        values.put("x.totalBorn", hasDays ? totalBorn : null);
        values.put("x.farrowLossRate", hasDays ? percent(farrowLoss, totalBorn) : null);
        values.put("x.weakRaisedRate", hasDays ? percent(weakRaised, totalBorn) : null);
        if (daily) {
            values.put("x.returnEmptyAbortion", hasDays ? returnEmptyAbortion : null);
        }
        // 期末类：取期内最后一天的日表；结构取期末及以前最近一次有记录的日子，须落在本期内。
        FarmIndicatorRecordVo last = days.isEmpty() ? null : days.lastEntry().getValue();
        values.put("x.totalStock", last == null ? null : last.getTotalStockCount());
        values.put("x.nonprodSow", last == null ? null : last.getEndNonprodSowCount());
        if (lastStructure != null && !lastStructure.getKey().isBefore(period.start())) {
            lastStructure.getValue().forEach((key, count) -> values.put("x.struct." + key, count));
        }
    }

    private NavigableMap<LocalDate, Map<String, Integer>> structure(LocalDate from, LocalDate to) {
        NavigableMap<LocalDate, Map<String, Integer>> byDay = new TreeMap<>();
        for (StructureDayRow row : stockStructureMapper.selectRange(currentTenant(), from, to)) {
            byDay.computeIfAbsent(row.statDate(), ignored -> new LinkedHashMap<>())
                .put(row.dimension() + "." + row.bucket(), row.headCount());
        }
        return byDay;
    }

    private static Integer sum(Map<String, Object> values, String... fields) {
        int total = 0;
        boolean any = false;
        for (String field : fields) {
            if (values.get(field) instanceof Number number) {
                total += number.intValue();
                any = true;
            }
        }
        return any ? total : null;
    }

    private static BigDecimal percent(int numerator, int denominator) {
        return denominator == 0 ? BigDecimal.ZERO.setScale(2)
            : BigDecimal.valueOf(numerator * 100L).divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private static int zero(Integer value) {
        return value == null ? 0 : value;
    }

    private static String currentTenant() {
        String tenant = TenantHelper.getTenantId();
        return tenant == null || tenant.isEmpty() ? DEFAULT_TENANT : tenant;
    }
}
