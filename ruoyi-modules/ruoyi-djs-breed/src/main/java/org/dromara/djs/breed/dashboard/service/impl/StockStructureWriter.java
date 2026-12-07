package org.dromara.djs.breed.dashboard.service.impl;

import lombok.RequiredArgsConstructor;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.breed.core.service.AgeBucketing;
import org.dromara.djs.breed.core.service.IAgeBucketingService;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets.Dimension;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.StructureRow;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 重写某日的养殖存栏结构（D-0235 / D-0236 / D-0239）。
 *
 * <p>当日没有收盘快照（上线前）时只清空不写，导出显示为空而不是 0。</p>
 *
 * <p>必须在当日快照重放和 {@code dailyGroups} 之后调用：母猪状态、胎次、怀孕天数、后备周龄读同一份快照，
 * 育肥与仔猪日龄用期末分群的同一批猪，所以各维度之和与日表期末存栏一致。后备周龄、育肥日龄、仔猪日龄
 * 按出生日期算，分档与小程序库存分布同源（{@link IAgeBucketingService}）。先删后写，重跑幂等。</p>
 */
@Component
@RequiredArgsConstructor
class StockStructureWriter {

    private final StockStructureMapper mapper;
    private final IAgeBucketingService ageBucketing;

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

        AgeBucketing reserveBuckets = ageBucketing.forPigType(IAgeBucketingService.RESERVE);
        Map<String, Integer> reserve = emptyCounts(reserveBuckets);
        mapper.reserveBirthCounts(tenantId, day).forEach(row ->
            reserve.merge(bucketOf(reserveBuckets, row.birthDate(), day), row.headCount(), Integer::sum));
        counts.put(Dimension.RESERVE_WEEKS, reserve);

        counts.put(Dimension.FATTENING_AGE, bucket(ageBucketing.forPigType(IAgeBucketingService.FATTENING),
            groups.fatteningBirths(), day));
        counts.put(Dimension.PIGLET_AGE, bucket(ageBucketing.forPigType(IAgeBucketingService.PIGLET),
            groups.pigletBirths(), day));
        return counts;
    }

    /** 全部分段 + 出生日期未知，按顺序、初值 0。 */
    static Map<String, Integer> emptyCounts(AgeBucketing buckets) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String label : buckets.labels()) {
            counts.put(label, 0);
        }
        counts.put(StockStructureBuckets.UNKNOWN, 0);
        return counts;
    }

    static String bucketOf(AgeBucketing buckets, LocalDate birthDate, LocalDate day) {
        if (birthDate == null || birthDate.isAfter(day)) {
            return StockStructureBuckets.UNKNOWN;
        }
        return buckets.labelOf(ChronoUnit.DAYS.between(birthDate, day));
    }

    private static Map<String, Integer> bucket(AgeBucketing buckets, List<LocalDate> births, LocalDate day) {
        Map<String, Integer> counts = emptyCounts(buckets);
        births.forEach(birth -> counts.merge(bucketOf(buckets, birth, day), 1, Integer::sum));
        return counts;
    }
}
