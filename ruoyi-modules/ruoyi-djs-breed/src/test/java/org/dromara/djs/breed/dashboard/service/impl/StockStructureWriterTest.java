package org.dromara.djs.breed.dashboard.service.impl;

import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.breed.core.service.AgeBucketing;
import org.dromara.djs.breed.core.service.IAgeBucketingService;
import org.dromara.djs.breed.core.service.impl.AgeBucketingServiceImpl;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets;
import org.dromara.djs.breed.dashboard.domain.StockStructureBuckets.Dimension;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.BirthCount;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.CodeCount;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.DaysCount;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.ParityCount;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper.StructureRow;
import org.dromara.djs.breed.production.domain.vo.FattenAgeStageVo;
import org.dromara.djs.breed.production.service.IFattenAgeStageService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.time.LocalDate;
import java.util.ArrayList;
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
    /** 甲方 12-02 调整后的育肥日龄阶段配置（与生产后台一致）。 */
    private static final int[][] STAGES = {{22, 100}, {101, 150}, {151, 200}, {201, 235}, {236, 270}, {271, 300},
        {301, 330}, {331, 350}, {351, 365}, {366, 1000}};

    private static IAgeBucketingService buckets() {
        IFattenAgeStageService config = mock(IFattenAgeStageService.class);
        List<FattenAgeStageVo> stages = new ArrayList<>();
        for (int[] s : STAGES) {
            FattenAgeStageVo vo = new FattenAgeStageVo();
            vo.setStartAge(s[0]);
            vo.setEndAge(s[1]);
            stages.add(vo);
        }
        when(config.queryList()).thenReturn(stages);
        return new AgeBucketingServiceImpl(config);
    }

    @ParameterizedTest
    @CsvSource({"0,D0_30", "30,D0_30", "31,D31_60", "90,D61_90", "115,D91_115", "116,D116PLUS", "-1,UNKNOWN"})
    void pregnancyDayBoundaries(int days, String bucket) {
        assertThat(StockStructureBuckets.pregnancyDays(days)).isEqualTo(bucket);
    }

    @ParameterizedTest
    @CsvSource({"0,1-5日", "5,1-5日", "6,6-10日", "10,6-10日", "11,11-15日", "25,21-25日", "26,25日以上"})
    void pigletBucketsMatchMiniapp(int age, String bucket) {
        assertThat(StockStructureWriter.bucketOf(buckets().forPigType(IAgeBucketingService.PIGLET), DAY.minusDays(age), DAY))
            .isEqualTo(bucket);
    }

    @ParameterizedTest
    @CsvSource({"0,15周以下", "111,15周以下", "112,16-20周", "146,16-20周", "147,21-25周", "251,31-35周", "252,36周以上"})
    void reserveWeeksCountFromBirthLikeMiniapp(int age, String bucket) {
        assertThat(StockStructureWriter.bucketOf(buckets().forPigType(IAgeBucketingService.RESERVE), DAY.minusDays(age), DAY))
            .isEqualTo(bucket);
    }

    @ParameterizedTest
    @CsvSource({"10,22-100日", "22,22-100日", "100,22-100日", "101,101-150日", "235,201-235日", "365,351-365日",
        "366,366-1000日", "1000,366-1000日", "1001,1000日以上"})
    void fatteningBucketsFollowBackOfficeStages(int age, String bucket) {
        assertThat(StockStructureWriter.bucketOf(buckets().forPigType(IAgeBucketingService.FATTENING), DAY.minusDays(age), DAY))
            .isEqualTo(bucket);
    }

    @Test
    void missingOrFutureBirthIsUnknown() {
        AgeBucketing piglet = buckets().forPigType(IAgeBucketingService.PIGLET);
        assertThat(StockStructureWriter.bucketOf(piglet, null, DAY)).isEqualTo(StockStructureBuckets.UNKNOWN);
        assertThat(StockStructureWriter.bucketOf(piglet, DAY.plusDays(1), DAY)).isEqualTo(StockStructureBuckets.UNKNOWN);
        assertThat(StockStructureBuckets.parity(0)).isEqualTo("P0");
        assertThat(StockStructureBuckets.parity(9)).isEqualTo("P6PLUS");
        assertThat(StockStructureBuckets.sowStatus("")).isEqualTo(StockStructureBuckets.UNKNOWN);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rebuildWritesEveryBucketAndKeepsGroupTotals() {
        StockStructureMapper mapper = mock(StockStructureMapper.class);
        when(mapper.snapshotSize(TENANT, DAY)).thenReturn(10);
        when(mapper.sowStatusCounts(TENANT, DAY)).thenReturn(List.of(new CodeCount("PZ", 3), new CodeCount("HB", 2),
            new CodeCount("", 1)));
        when(mapper.parityCounts(TENANT, DAY)).thenReturn(List.of(new ParityCount(0, 1), new ParityCount(7, 2)));
        when(mapper.pregnancyDayCounts(TENANT, DAY)).thenReturn(List.of(new DaysCount(10, 2), new DaysCount(null, 1)));
        when(mapper.reserveBirthCounts(TENANT, DAY)).thenReturn(List.of(
            new BirthCount(DAY.minusDays(200), 1), new BirthCount(null, 1)));
        var groups = new ProductionIndicatorCalculator.DailyGroups(3, 4, 4, 2, 0,
            Arrays.asList(DAY.minusDays(50), DAY.minusDays(120), DAY.minusDays(120), null), List.of(DAY.minusDays(3), DAY));

        Map<Dimension, Map<String, Integer>> counts;
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            tenant.when(() -> TenantHelper.ignore(any(Runnable.class))).thenAnswer(call -> {
                ((Runnable) call.getArgument(0)).run();
                return null;
            });
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(call -> ((Supplier<Object>) call.getArgument(0)).get());
            counts = new StockStructureWriter(mapper, buckets()).rebuild(TENANT, DAY, groups);
        }

        assertThat(counts.get(Dimension.SOW_STATUS)).containsEntry("PZ", 3).containsEntry("HB", 2)
            .containsEntry(StockStructureBuckets.UNKNOWN, 1).containsEntry("FM", 0);
        assertThat(counts.get(Dimension.PARITY)).containsEntry("P0", 1).containsEntry("P6PLUS", 2);
        assertThat(counts.get(Dimension.PREG_DAYS)).containsEntry("D0_30", 2).containsEntry(StockStructureBuckets.UNKNOWN, 1);
        assertThat(counts.get(Dimension.RESERVE_WEEKS)).as("200 日龄 = 28 周")
            .containsEntry("26-30周", 1).containsEntry(StockStructureBuckets.UNKNOWN, 1);
        assertThat(counts.get(Dimension.FATTENING_AGE)).containsEntry("22-100日", 1).containsEntry("101-150日", 2)
            .containsEntry(StockStructureBuckets.UNKNOWN, 1).containsKey("1000日以上");
        assertThat(counts.get(Dimension.PIGLET_AGE)).containsEntry("1-5日", 2);

        ArgumentCaptor<List<StructureRow>> rows = ArgumentCaptor.forClass(List.class);
        verify(mapper).deleteDay(TENANT, DAY);
        verify(mapper).insertDay(eq(TENANT), eq(DAY), rows.capture());
        int expected = counts.values().stream().mapToInt(Map::size).sum();
        assertThat(rows.getValue()).hasSize(expected);
        assertThat(counts.get(Dimension.FATTENING_AGE)).hasSize(STAGES.length + 2);
    }

    @Test
    void dayWithoutSnapshotOnlyClearsRows() {
        StockStructureMapper mapper = mock(StockStructureMapper.class);
        when(mapper.snapshotSize(TENANT, DAY)).thenReturn(0);
        var groups = new ProductionIndicatorCalculator.DailyGroups(0, 0, 0, 0, 0, List.of(), List.of());

        Map<Dimension, Map<String, Integer>> counts;
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(call -> ((Supplier<?>) call.getArgument(0)).get());
            counts = new StockStructureWriter(mapper, buckets()).rebuild(TENANT, DAY, groups);
        }

        assertThat(counts).isEmpty();
        verify(mapper).deleteDay(TENANT, DAY);
        verify(mapper, never()).insertDay(any(), any(), any());
    }
}
