package org.dromara.djs.plant.indicator;

import org.dromara.djs.plant.indicator.domain.ProductionIndicator.Daily;
import org.dromara.djs.plant.indicator.domain.ProductionIndicator.Annual;
import org.dromara.djs.plant.indicator.domain.ProductionIndicator.Monthly;
import org.dromara.djs.plant.indicator.mapper.PlantPlotSnapshotMapper;
import org.dromara.djs.plant.indicator.mapper.PlantProductionIndicatorMapper;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper.DailyPerformance;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper.Detail;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper.Member;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper.Performance;
import org.dromara.djs.plant.indicator.service.PlotSnapshotService;
import org.dromara.djs.plant.indicator.service.ProductionIndicatorService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("dev")
class ProductionIndicatorServiceTest {

    @Test
    void replayOneDayRefreshesWholeMonthWithOtherActualPlantingDays() {
        ProductionIndicatorSourceMapper source = mock(ProductionIndicatorSourceMapper.class);
        PlantProductionIndicatorMapper mapper = mock(PlantProductionIndicatorMapper.class);
        ProductionIndicatorService service = new ProductionIndicatorService(source, mapper,
            new PlotSnapshotService(mock(PlantPlotSnapshotMapper.class)));
        LocalDate day = LocalDate.of(2025, 10, 15);
        when(source.selectDetails("1001", 2025, LocalDate.of(2026, 1, 1))).thenReturn(List.of(
            new Detail(1, 10L, 11L, BigDecimal.valueOf(5), day, null, 2025, 10, 1L, day.minusDays(3), null, null),
            new Detail(2, 10L, 11L, BigDecimal.valueOf(5), day.minusDays(1), null, 2025, 10, 1L, day.minusDays(3), null, null)));

        // 月度人均采摘绩效要整月的采摘估算：取数覆盖 10 月全月。
        when(source.selectDailyPerformance("1001", LocalDate.of(2025, 10, 1), LocalDate.of(2025, 11, 1)))
            .thenReturn(List.of(new DailyPerformance(day, 77L, new BigDecimal("24")),
                new DailyPerformance(day.minusDays(5), 88L, new BigDecimal("16"))));
        when(source.selectTeamMembers("1001", LocalDate.of(2025, 1, 1), LocalDate.of(2026, 1, 1)))
            .thenReturn(List.of(new Member(77L, 1L, day, null), new Member(77L, 2L, day, day.plusDays(1)),
                new Member(88L, 1L, day.minusDays(30), null), new Member(88L, 3L, day.minusDays(30), null),
                new Member(99L, 4L, day.minusDays(30), null)));
        when(source.selectPerformance("1001", "2025-01", "2025-12"))
            .thenReturn(List.of(new Performance("2025-10", new BigDecimal("30"))));

        service.recalculate(day, day);

        ArgumentCaptor<Daily> daily = ArgumentCaptor.forClass(Daily.class);
        verify(mapper).upsertDaily(anyLong(), daily.capture());
        assertThat(daily.getValue().plantedPlotCount()).isEqualTo(1);
        // 当天只有 77 组采摘：24 ÷ 当天在册 2 人。
        assertThat(daily.getValue().harvestPerformancePerPersonEstimate()).as("种植 25").isEqualByComparingTo("12.00");
        ArgumentCaptor<Monthly> monthly = ArgumentCaptor.forClass(Monthly.class);
        verify(mapper).upsertMonthly(anyLong(), monthly.capture());
        assertThat(monthly.getValue().plantedPlotCount()).isEqualTo(2);
        assertThat(monthly.getValue().plantedArea()).isEqualByComparingTo("10");
        // D-0240：（24 + 16）÷ 有采摘班组 77、88 在月末的人数之和（1 + 2，同一人在两组各计一次；99 组没采摘不计）。
        assertThat(monthly.getValue().harvestPerformancePerPerson()).as("种植 44").isEqualByComparingTo("13.33");
        ArgumentCaptor<Annual> annual = ArgumentCaptor.forClass(Annual.class);
        verify(mapper).upsertAnnual(anyLong(), annual.capture());
        // 年值仍是月结绩效 30 ÷ 年末全部在册成员（1、3、4 三人）。
        assertThat(annual.getValue().harvestPerformancePerPerson()).as("种植 62").isEqualByComparingTo("10.00");
    }
}
