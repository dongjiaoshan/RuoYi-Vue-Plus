package org.dromara.djs.breed.dashboard.service.impl;

import lombok.RequiredArgsConstructor;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets.Dimension;
import org.dromara.djs.breed.dashboard.mapper.ProductionIndicatorMapper;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.StructureRow;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 重写某日的养殖存栏结构（D-0235 / D-0236）。
 *
 * <p>当日没有收盘快照（上线前）时只清空不写，导出显示为空而不是 0。</p>
 *
 * <p>必须在当日快照重放和 {@code dailyGroups} 之后调用：母猪状态、胎次、怀孕天数、后备周龄读同一份快照，
 * 育肥与仔猪日龄直接用期末分群时得到的分档，所以各维度之和与日表期末存栏一致。先删后写，重跑幂等。</p>
 */
@Component
@RequiredArgsConstructor
class StockStructureWriter {

    private final StockStructureMapper mapper;
    private final ProductionIndicatorMapper productionMapper;

    Map<Dimension, Map<String, Integer>> rebuild(String tenantId, LocalDate day,
                                                 ProductionIndicatorCalculator.DailyGroups groups) {
        if (mapper.snapshotSize(tenantId, day) == 0) {
            TenantHelper.ignore(() -> mapper.deleteDay(tenantId, day));
            return Map.of();
        }
        Map<Dimension, Map<String, Integer>> counts = compute(tenantId, day, groups);
        List<StructureRow> rows = new ArrayList<>();
        counts.forEach((dimension, buckets) -> buckets.forEach((bucket, headCount) ->
            rows.add(new StructureRow(dimension.name(), bucket, headCount))));
        TenantHelper.ignore(() -> {
            mapper.deleteDay(tenantId, day);
            mapper.insertDay(tenantId, day, rows);
        });
        return counts;
    }

    Map<Dimension, Map<String, Integer>> compute(String tenantId, LocalDate day,
                                                 ProductionIndicatorCalculator.DailyGroups groups) {
        Map<Dimension, Map<String, Integer>> counts = new EnumMap<>(Dimension.class);

        Map<String, Integer> status = StockStructureBuckets.emptyCounts(Dimension.SOW_STATUS);
        mapper.sowStatusCounts(tenantId, day).forEach(row ->
            status.merge(StockStructureBuckets.sowStatus(row.code()), row.headCount(), Integer::sum));
        counts.put(Dimension.SOW_STATUS, status);

        Map<String, Integer> parity = StockStructureBuckets.emptyCounts(Dimension.PARITY);
        mapper.parityCounts(tenantId, day).forEach(row ->
            parity.merge(StockStructureBuckets.parity(row.parity()), row.headCount(), Integer::sum));
        counts.put(Dimension.PARITY, parity);

        Map<String, Integer> pregnancy = StockStructureBuckets.emptyCounts(Dimension.PREG_DAYS);
        mapper.pregnancyDayCounts(tenantId, day).forEach(row ->
            pregnancy.merge(StockStructureBuckets.pregnancyDays(row.days()), row.headCount(), Integer::sum));
        counts.put(Dimension.PREG_DAYS, pregnancy);

        Map<String, Integer> reserve = StockStructureBuckets.emptyCounts(Dimension.RESERVE_WEEKS);
        productionMapper.introducedReserveEntries(tenantId, day).forEach(row ->
            reserve.merge(StockStructureBuckets.reserveWeeks(row.entryDate(), day), row.headCount(), Integer::sum));
        counts.put(Dimension.RESERVE_WEEKS, reserve);

        counts.put(Dimension.FATTENING_AGE, groups.fatteningAges());
        counts.put(Dimension.PIGLET_AGE, groups.pigletAges());
        return counts;
    }
}
