package org.dromara.djs.plant.indicator.export;

import lombok.RequiredArgsConstructor;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.common.export.ExportGranularity;
import org.dromara.djs.common.export.ExportPeriods;
import org.dromara.djs.common.export.ExportPeriods.Period;
import org.dromara.djs.common.export.IndicatorExportProvider;
import org.dromara.djs.common.export.IndicatorExportQuery;
import org.dromara.djs.common.export.IndicatorExportRow;
import org.dromara.djs.common.export.IndicatorValues;
import org.dromara.djs.plant.indicator.domain.ProductionIndicator.Annual;
import org.dromara.djs.plant.indicator.domain.ProductionIndicator.Daily;
import org.dromara.djs.plant.indicator.domain.ProductionIndicator.Monthly;
import org.dromara.djs.plant.indicator.domain.ProductionIndicator.Report;
import org.dromara.djs.plant.indicator.mapper.PlantExportMapper;
import org.dromara.djs.plant.indicator.mapper.PlantExportMapper.DayWeight;
import org.dromara.djs.plant.indicator.mapper.PlantPlotSnapshotMapper.PickingTotals;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper;
import org.dromara.djs.plant.indicator.service.PlotSnapshotService;
import org.dromara.djs.plant.indicator.service.ProductionIndicatorService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * 种植板块导出：日、月、年都取种植生产指标报表（与后台、小程序同源）。
 *
 * <p>看板额外指标（字段加 {@code x.} 前缀，D-0237）：计划量按计划最早采摘日加总；可采摘面积与品种数、
 * 年末作物数量取期内最后一次收工快照。</p>
 */
@Component
@RequiredArgsConstructor
public class PlantIndicatorExportProvider implements IndicatorExportProvider {

    private static final String DEFAULT_TENANT = "1001";

    private final ProductionIndicatorService indicatorService;
    private final PlotSnapshotService snapshotService;
    private final PlantExportMapper exportMapper;
    private final ProductionIndicatorSourceMapper sourceMapper;

    @Override
    public String domain() {
        return "plant";
    }

    @Override
    public String label() {
        return "种植";
    }

    @Override
    public int order() {
        return 2;
    }

    @Override
    public List<IndicatorExportRow> rows(IndicatorExportQuery query) {
        List<Period> periods = ExportPeriods.of(query);
        LocalDate start = periods.getFirst().start();
        LocalDate end = periods.getLast().end();
        Report report = indicatorService.query(start, end);
        Map<LocalDate, Daily> days = new HashMap<>();
        report.daily().forEach(day -> days.put(day.statDate(), day));
        Map<YearMonth, Monthly> months = new HashMap<>();
        report.monthly().forEach(month -> months.put(YearMonth.from(month.statMonth()), month));
        Map<Integer, Annual> years = new HashMap<>();
        report.annual().forEach(year -> years.put(year.statYear(), year));
        NavigableMap<LocalDate, BigDecimal> planYield = new TreeMap<>();
        for (DayWeight row : exportMapper.selectPlanYieldByDay(currentTenant(), start, end)) {
            planYield.put(row.day(), row.weight());
        }
        NavigableMap<LocalDate, PickingTotals> picking = snapshotService.pickingTotals(currentTenant(), start, end);
        NavigableMap<LocalDate, Daily> dailyByDate = new TreeMap<>(days);

        Map<LocalDate, BigDecimal> pickPerformance = new HashMap<>();
        if (query.granularity() == ExportGranularity.DAY) {
            sourceMapper.selectDailyPerformance(currentTenant(), start, end.plusDays(1))
                .forEach(row -> pickPerformance.merge(row.date(), row.amount(), BigDecimal::add));
        }

        List<IndicatorExportRow> rows = new ArrayList<>();
        for (Period period : periods) {
            Map<String, Object> values = switch (query.granularity()) {
                case DAY -> IndicatorValues.of(days.get(period.start()));
                case MONTH -> IndicatorValues.of(months.get(YearMonth.from(period.start())));
                case YEAR -> IndicatorValues.of(years.get(period.start().getYear()));
            };
            values.put("x.planYield", planYield.subMap(period.start(), true, period.end(), true).values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add));
            Map.Entry<LocalDate, PickingTotals> lastPicking = picking.floorEntry(period.end());
            if (lastPicking != null && !lastPicking.getKey().isBefore(period.start())) {
                values.put("x.pickingArea", lastPicking.getValue().pickingArea());
                values.put("x.pickingCropCount", lastPicking.getValue().pickingCropCount());
            }
            if (query.granularity() == ExportGranularity.YEAR) {
                Map.Entry<LocalDate, Daily> lastDay = dailyByDate.floorEntry(period.end());
                if (lastDay != null && !lastDay.getKey().isBefore(period.start())) {
                    values.put("x.inFieldCropCountEnd", lastDay.getValue().inFieldCropCount());
                }
            }
            // 采摘绩效总额（D-0245）：与人均采摘绩效同一来源，日表还没算到的日子留空。
            if (query.granularity() == ExportGranularity.DAY && days.containsKey(period.start())) {
                values.put("x.pickPerformanceAmount",
                    pickPerformance.getOrDefault(period.start(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP));
            }
            rows.add(new IndicatorExportRow(period.label(), null, values));
        }
        return rows;
    }

    @Override
    public List<String> dataNotes(IndicatorExportQuery query) {
        return List.of(
            "空闲、在田、待退茬、超期、可采摘等地块状态按每天 23:50 收工记录，从系统开始记录那天起才有数，之前为空；月、年取期末那天。",
            "未处理完成地块数同样按每天收工状态统计，在该指标开始采集前的历史日期为空。",
            "部分种植明细的预计产量填的是 100、300 等占位值，产量达成率和计划量会因此偏离实际。",
            "人均采摘绩效按班组成员数计算，系统没有出勤记录。");
    }

    private static String currentTenant() {
        String tenant = TenantHelper.getTenantId();
        return tenant == null || tenant.isEmpty() ? DEFAULT_TENANT : tenant;
    }
}
