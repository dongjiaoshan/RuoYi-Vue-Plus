package org.dromara.djs.warehouse.stat.export;

import lombok.RequiredArgsConstructor;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.common.export.ExportGranularity;
import org.dromara.djs.common.export.ExportPeriods;
import org.dromara.djs.common.export.ExportPeriods.Period;
import org.dromara.djs.common.export.IndicatorExportProvider;
import org.dromara.djs.common.export.IndicatorExportQuery;
import org.dromara.djs.common.export.IndicatorExportRow;
import org.dromara.djs.common.export.IndicatorValues;
import org.dromara.djs.warehouse.stat.domain.vo.WarehouseIndicatorRecordVo;
import org.dromara.djs.warehouse.stat.domain.vo.WarehouseMonthlyRecordVo;
import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper;
import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper.DayProduct;
import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper.DemandLine;
import org.dromara.djs.warehouse.stat.service.IWarehouseStatService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * 仓库板块导出：日取仓库日表，月取月表，年取年度汇总（与后台、小程序同源）。
 *
 * <p>看板额外指标（字段加 {@code x.} 前缀，D-0235 / D-0237）：需求类按需求日从需求单现算；
 * 生产产品品类数按期内有效生产去重；原料领用与退回按日表加总。</p>
 */
@Component
@RequiredArgsConstructor
public class WarehouseIndicatorExportProvider implements IndicatorExportProvider {

    private static final String DEFAULT_TENANT = "1001";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final IWarehouseStatService statService;
    private final WarehouseExportMapper exportMapper;

    @Override
    public String domain() {
        return "warehouse";
    }

    @Override
    public String label() {
        return "仓库";
    }

    @Override
    public int order() {
        return 3;
    }

    @Override
    public List<IndicatorExportRow> rows(IndicatorExportQuery query) {
        List<Period> periods = ExportPeriods.of(query);
        LocalDate start = periods.getFirst().start();
        LocalDate end = periods.getLast().end();
        NavigableMap<LocalDate, WarehouseIndicatorRecordVo> days = new TreeMap<>();
        statService.listDaily(start, end).forEach(day -> days.put(day.getStatDate(), day));
        Map<YearMonth, WarehouseMonthlyRecordVo> months = new HashMap<>();
        if (query.granularity() == ExportGranularity.MONTH) {
            statService.listMonthly(YearMonth.from(start).toString(), YearMonth.from(end).toString())
                .forEach(month -> months.put(YearMonth.parse(month.getStatMonth()), month));
        }
        String tenant = currentTenant();
        List<DemandLine> demand = exportMapper.selectDemandLines(tenant, start, end);
        List<DayProduct> produced = exportMapper.selectProducedVegProducts(tenant, start, end);
        PigBacklog backlog = new PigBacklog(exportMapper.selectPigDates(tenant), exportMapper.selectBarSideDates(tenant));
        LocalDate yesterday = LocalDate.now(ZONE).minusDays(1);

        List<IndicatorExportRow> rows = new ArrayList<>();
        for (Period period : periods) {
            Map<String, Object> values = switch (query.granularity()) {
                case DAY -> IndicatorValues.of(days.get(period.start()));
                case MONTH -> IndicatorValues.of(months.get(YearMonth.from(period.start())));
                case YEAR -> IndicatorValues.of(statService.getAnnual(period.start().getYear()));
            };
            DemandMetrics metrics = new DemandMetrics();
            demand.stream().filter(line -> within(line.demandDate(), period)).forEach(metrics::add);
            metrics.putInto(values);
            Set<Long> products = new HashSet<>();
            produced.stream().filter(row -> within(row.day(), period)).forEach(row -> products.add(row.productId()));
            values.put("x.producedSkuCount", products.size());
            putRawMaterial(values, days.subMap(period.start(), true, period.end(), true));
            // 积压类取期末那天，没过完的期取昨天（与日表同步到昨天）。
            if (!period.start().isAfter(yesterday)) {
                backlog.putInto(values, period.end().isAfter(yesterday) ? yesterday : period.end());
            }
            if (query.granularity() == ExportGranularity.DAY) {
                putDailyRates(values, days.get(period.start()));
            }
            rows.add(new IndicatorExportRow(period.label(), null, values));
        }
        return rows;
    }

    @Override
    public List<String> dataNotes(IndicatorExportQuery query) {
        return List.of(
            "冻库盘点差异率、冻库盘点损耗率暂不统计（核对表第 39、40 行）。",
            "待接收、待处理完成、超期未分割按单据日期还原每天收工时的数，取决于现场有没有及时点接收、处理完成、分割：没点完成的会一直累积。",
            "分割损耗在白条点「分割完成」时才产生；没点完成的白条，产出之外的重量还没算成损耗，分割率会偏低。",
            "果蔬需求满足率按需求日对齐当天的发货；打包扣量后没有发货记录的需求，这一天的实发计为 0。",
            "需求类指标按需求日统计，与当天是否屠宰、分割无关；逐日相加等于月值。",
            "果蔬打包规格合格率按「不低于标准重、最多超 3%」判定，实际打包普遍超重，所以合格率偏低。",
            "按份下单的猪肉按产品名或规格里的单份重量折算 kg，解析不出单份重量的计入「猪肉需求未折算份数」。");
    }

    private static void putRawMaterial(Map<String, Object> values, Map<LocalDate, WarehouseIndicatorRecordVo> days) {
        if (days.isEmpty()) {
            return;
        }
        BigDecimal pick = BigDecimal.ZERO;
        BigDecimal back = BigDecimal.ZERO;
        for (WarehouseIndicatorRecordVo day : days.values()) {
            pick = pick.add(zero(day.getProdPickWeight()));
            back = back.add(zero(day.getVegProdReturnWeight()));
        }
        values.put("x.rawPickWeight", pick);
        values.put("x.rawReturnWeight", back);
        values.put("x.rawReturnRate", pick.signum() == 0 ? BigDecimal.ZERO.setScale(2)
            : back.multiply(BigDecimal.valueOf(100)).divide(pick, 2, RoundingMode.HALF_UP));
    }

    /**
     * D-0238：规格合格率、打包损耗率的日度值，与月度同一公式：合格件 ÷ 设了标准重的件数；
     * （领用 − 退回 − 打包耗料）÷（领用 − 退回）。分母为 0 时留空。
     */
    static void putDailyRates(Map<String, Object> values, WarehouseIndicatorRecordVo day) {
        if (day == null) {
            return;
        }
        Integer standard = day.getVegStandardPortionCount();
        values.put("x.day.vegSpecQualifiedRate", standard == null || standard == 0 || day.getVegSpecQualifiedCount() == null ? null
            : BigDecimal.valueOf(day.getVegSpecQualifiedCount() * 100L).divide(BigDecimal.valueOf(standard), 2, RoundingMode.HALF_UP));
        BigDecimal netPickup = zero(day.getProdPickWeight()).subtract(zero(day.getVegProdReturnWeight()));
        BigDecimal packLoss = netPickup.subtract(zero(day.getVegPackUsageWeight()));
        values.put("x.day.netPickupWeight", netPickup);
        values.put("x.day.packLossWeight", packLoss);
        values.put("x.day.vegPackLossRate", netPickup.signum() == 0 ? null
            : packLoss.multiply(BigDecimal.valueOf(100)).divide(netPickup, 2, RoundingMode.HALF_UP));
    }

    private static boolean within(LocalDate day, Period period) {
        return day != null && !day.isBefore(period.start()) && !day.isAfter(period.end());
    }

    private static BigDecimal zero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String currentTenant() {
        String tenant = TenantHelper.getTenantId();
        return tenant == null || tenant.isEmpty() ? DEFAULT_TENANT : tenant;
    }
}
