package org.dromara.djs.breed.dashboard.service.impl;

import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets.Dimension;
import org.dromara.djs.breed.dashboard.mapper.ProductionIndicatorMapper;
import org.dromara.djs.breed.dashboard.mapper.ProductionIndicatorMapper.ReserveEntry;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.CodeCount;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.DaysCount;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.ParityCount;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.StructureRow;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("dev")
class StockStructureWriterTest {

    private static final String TENANT = "1001";
    private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

    @ParameterizedTest
    @CsvSource({"0,D0_30", "30,D0_30", "31,D31_60", "90,D61_90", "115,D91_115", "116,D116PLUS", "-1,UNKNOWN"})
    void pregnancyDayBoundaries(int days, String bucket) {
        assertThat(StockStructureBuckets.pregnancyDays(days)).isEqualTo(bucket);
    }

    @ParameterizedTest
    @CsvSource({"0,W0_4", "28,W0_4", "29,W5_8", "56,W5_8", "84,W9_12", "112,W13_16", "113,W17PLUS"})
    void reserveWeekBoundaries(int days, String bucket) {
        assertThat(StockStructureBuckets.reserveWeeks(DAY.minusDays(days), DAY)).isEqualTo(bucket);
    }

    @ParameterizedTest
    @CsvSource({"25,A0_25", "26,A26_55", "55,A26_55", "56,A56_85", "175,A146_175", "176,A176PLUS"})
    void fatteningAgeBoundaries(int age, String bucket) {
        assertThat(StockStructureBuckets.fatteningAge(DAY.minusDays(age), DAY)).isEqualTo(bucket);
    }

    @ParameterizedTest
    @CsvSource({"0,A0_6", "6,A0_6", "7,A7_13", "20,A14_20", "25,A21_25", "26,A26PLUS"})
    void pigletAgeBoundaries(int age, String bucket) {
        assertThat(StockStructureBuckets.pigletAge(DAY.minusDays(age), DAY)).isEqualTo(bucket);
    }

    @Test
    void missingDatesAndParityOverflowFallIntoTheirOwnBuckets() {
        assertThat(StockStructureBuckets.pigletAge(null, DAY)).isEqualTo(StockStructureBuckets.UNKNOWN);
        assertThat(StockStructureBuckets.fatteningAge(DAY.plusDays(1), DAY)).isEqualTo(StockStructureBuckets.UNKNOWN);
        assertThat(StockStructureBuckets.reserveWeeks(null, DAY)).isEqualTo(StockStructureBuckets.UNKNOWN);
        assertThat(StockStructureBuckets.pregnancyDays(null)).isEqualTo(StockStructureBuckets.UNKNOWN);
        assertThat(StockStructureBuckets.parity(0)).isEqualTo("P0");
        assertThat(StockStructureBuckets.parity(9)).isEqualTo("P6PLUS");
        assertThat(StockStructureBuckets.sowStatus("")).isEqualTo(StockStructureBuckets.UNKNOWN);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rebuildWritesEveryBucketAndKeepsGroupTotals() {
        StockStructureMapper mapper = mock(StockStructureMapper.class);
        ProductionIndicatorMapper production = mock(ProductionIndicatorMapper.class);
        when(mapper.snapshotSize(TENANT, DAY)).thenReturn(10);
        when(mapper.sowStatusCounts(TENANT, DAY)).thenReturn(List.of(new CodeCount("PZ", 3), new CodeCount("HB", 2),
            new CodeCount("", 1)));
        when(mapper.parityCounts(TENANT, DAY)).thenReturn(List.of(new ParityCount(0, 1), new ParityCount(7, 2)));
        when(mapper.pregnancyDayCounts(TENANT, DAY)).thenReturn(List.of(new DaysCount(10, 2), new DaysCount(null, 1)));
        when(production.introducedReserveEntries(TENANT, DAY)).thenReturn(List.of(
            new ReserveEntry(DAY.minusDays(3), 1), new ReserveEntry(null, 1)));
        Map<String, Integer> fattening = StockStructureBuckets.emptyCounts(Dimension.FATTENING_AGE);
        fattening.put("A26_55", 4);
        Map<String, Integer> piglets = StockStructureBuckets.emptyCounts(Dimension.PIGLET_AGE);
        piglets.put("A0_6", 5);
        var groups = new ProductionIndicatorCalculator.DailyGroups(3, 4, 4, 5, 0, fattening, piglets);

        Map<Dimension, Map<String, Integer>> counts;
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            tenant.when(() -> TenantHelper.ignore(any(Runnable.class))).thenAnswer(call -> {
                ((Runnable) call.getArgument(0)).run();
                return null;
            });
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(call -> ((Supplier<Object>) call.getArgument(0)).get());
            counts = new StockStructureWriter(mapper, production).rebuild(TENANT, DAY, groups);
        }

        assertThat(counts.get(Dimension.SOW_STATUS)).containsEntry("PZ", 3).containsEntry("HB", 2)
            .containsEntry(StockStructureBuckets.UNKNOWN, 1).containsEntry("FM", 0);
        assertThat(counts.get(Dimension.PARITY)).containsEntry("P0", 1).containsEntry("P6PLUS", 2);
        assertThat(counts.get(Dimension.PREG_DAYS)).containsEntry("D0_30", 2).containsEntry(StockStructureBuckets.UNKNOWN, 1);
        assertThat(counts.get(Dimension.RESERVE_WEEKS)).containsEntry("W0_4", 1).containsEntry(StockStructureBuckets.UNKNOWN, 1);
        assertThat(counts.get(Dimension.FATTENING_AGE).values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(4);
        assertThat(counts.get(Dimension.PIGLET_AGE).values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(5);

        ArgumentCaptor<List<StructureRow>> rows = ArgumentCaptor.forClass(List.class);
        verify(mapper).deleteDay(TENANT, DAY);
        verify(mapper).insertDay(eq(TENANT), eq(DAY), rows.capture());
        int bucketTotal = Arrays.stream(Dimension.values()).mapToInt(d -> StockStructureBuckets.buckets(d).size()).sum();
        assertThat(rows.getValue()).hasSize(bucketTotal);
    }

    @Test
    void dayWithoutSnapshotOnlyClearsRows() {
        StockStructureMapper mapper = mock(StockStructureMapper.class);
        when(mapper.snapshotSize(TENANT, DAY)).thenReturn(0);
        var groups = new ProductionIndicatorCalculator.DailyGroups(0, 0, 0, 0, 0,
            StockStructureBuckets.emptyCounts(Dimension.FATTENING_AGE), StockStructureBuckets.emptyCounts(Dimension.PIGLET_AGE));

        Map<Dimension, Map<String, Integer>> counts;
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(call -> ((Supplier<?>) call.getArgument(0)).get());
            counts = new StockStructureWriter(mapper, mock(ProductionIndicatorMapper.class)).rebuild(TENANT, DAY, groups);
        }

        assertThat(counts).isEmpty();
        verify(mapper).deleteDay(TENANT, DAY);
        verify(mapper, never()).insertDay(any(), any(), any());
    }
}
