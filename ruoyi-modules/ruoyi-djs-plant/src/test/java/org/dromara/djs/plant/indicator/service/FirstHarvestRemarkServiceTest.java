package org.dromara.djs.plant.indicator.service;

import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.mapper.FarmRecordsMapper;
import org.dromara.djs.plant.farm.service.FarmCycleCalculator.Cycle;
import org.dromara.djs.plant.farm.service.FarmCycleService;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper.DockDispatch;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper.DockReceipt;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper.Inbound;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
class FirstHarvestRemarkServiceTest {

    private static final LocalDate START = LocalDate.of(2026, 6, 10);
    private static final LocalDate RUN_DAY = START.plusDays(12);
    private static final String TENANT = "1001";
    private static final long PLOT = 2;
    private static final long CROP = 3;

    @Mock private FarmRecordsMapper records;
    @Mock private FarmCycleService cycles;
    @Mock private ProductionIndicatorSourceMapper indicators;
    private FirstHarvestRemarkService service;

    @BeforeEach
    void setUp() {
        service = new FirstHarvestRemarkService(records, cycles, indicators);
    }

    @Test
    void nullBusinessDayUsesYesterdayInShanghai() {
        LocalDate today = LocalDate.now(ZoneId.of(ProductionIndicatorService.BUSINESS_ZONE));
        fixture(null, null, null);
        when(indicators.selectInbound(TENANT, START, today)).thenReturn(List.of(inbound(START, "2")));

        service.refresh(null);

        verify(indicators).selectInbound(TENANT, START, today);
        verify(records).updateFirstHarvestRemark(TENANT, 1L, null, "首日采收2KG");
    }

    @Test
    void sumsOnlyFirstBusinessDayAndReusesDockEvidenceThenCorrectsLateStock() {
        FarmRecords start = fixture("工人原话", null, null);
        LocalDate first = START.plusDays(1);
        var initial = List.of(inbound(first, "5.200"), inbound(first, "4.300"),
            inbound(first.plusDays(1), "89"), new Inbound(START, PLOT, 9L, null, BigDecimal.TEN));
        when(indicators.selectInbound(TENANT, START, RUN_DAY.plusDays(1)))
            .thenReturn(initial, initial, List.of(inbound(START, "2.125"), inbound(first, "5.2")));
        when(indicators.selectDockDispatches(TENANT, RUN_DAY.plusDays(1))).thenReturn(List.of(
            new DockDispatch(first.atTime(8, 0), PLOT, CROP, 5L, new BigDecimal("3"), "direct"),
            new DockDispatch(first.atTime(8, 0), PLOT, CROP, 6L, new BigDecimal("5.2"), "transfer")));
        when(indicators.selectDockReceipts(TENANT, RUN_DAY.plusDays(1))).thenReturn(List.of(
            new DockReceipt(1, first.atTime(9, 0), PLOT, CROP, 5L, new BigDecimal("3"), BigDecimal.ZERO),
            new DockReceipt(2, first.atTime(9, 0), PLOT, CROP, 6L, new BigDecimal("5.2"), BigDecimal.ZERO),
            new DockReceipt(3, first.atTime(9, 0), PLOT, CROP, 7L, new BigDecimal("20"), BigDecimal.ZERO)));

        service.refresh(RUN_DAY);
        verify(records).updateFirstHarvestRemark(TENANT, 1L, "工人原话", "工人原话；首日采收12.5KG");

        start.setRemark("工人原话；首日采收12.5KG");
        clearInvocations(records);
        service.refresh(RUN_DAY);
        verify(records, never()).updateFirstHarvestRemark(any(), any(), any(), any());

        service.refresh(RUN_DAY);
        verify(records).updateFirstHarvestRemark(TENANT, 1L, "工人原话；首日采收12.5KG", "工人原话；首日采收2.125KG");
    }

    @Test
    void countsLegacyInboundByPlotOnTheFirstEligibleDay() {
        fixture(null, START.plusDays(2), START.plusDays(3));
        LocalDate first = START.plusDays(1);
        when(indicators.selectInbound(TENANT, START, RUN_DAY.plusDays(1))).thenReturn(List.of(
            new Inbound(START.minusDays(1), PLOT, null, null, BigDecimal.TEN),
            new Inbound(START, PLOT + 1, null, null, BigDecimal.TEN),
            new Inbound(START, PLOT, 9L, null, BigDecimal.TEN),
            new Inbound(first, PLOT, null, null, new BigDecimal("4.5")),
            inbound(first, "2"), inbound(first.plusDays(1), "30")));

        service.refresh(RUN_DAY);

        verify(records).updateFirstHarvestRemark(TENANT, 1L, null, "首日采收6.5KG");
    }

    @Test
    void appliesBothCycleBoundsAndSkipsOversizeRemark() {
        FarmRecords start = fixture(null, START.plusDays(1), START.plusDays(2));
        when(indicators.selectInbound(TENANT, START, RUN_DAY.plusDays(1)))
            .thenReturn(List.of(inbound(START.plusDays(2), "2")), List.of(inbound(START.plusDays(1), "3")));
        service.refresh(RUN_DAY);
        verify(records, never()).updateFirstHarvestRemark(any(), any(), any(), any());

        start.setRemark("字".repeat(498));
        service.refresh(RUN_DAY);
        verify(records, never()).updateFirstHarvestRemark(any(), any(), eq(start.getRemark()), any());
    }

    private FarmRecords fixture(String remark, LocalDate end, LocalDate next) {
        var detail = new PlantDetails();
        detail.setId(7L);
        detail.setPlotId(PLOT);
        detail.setCropId(CROP);
        var start = new FarmRecords();
        start.setId(1L);
        start.setPlotId(PLOT);
        start.setFarmDate(START);
        start.setPlantDetailId(detail.getId());
        start.setRemark(remark);
        when(records.selectList(any())).thenReturn(List.of(start));
        when(cycles.load(List.of(PLOT), TENANT)).thenReturn(Map.of(PLOT,
            List.of(new Cycle(detail, START.minusDays(8), next, START.minusDays(8), end, List.of(start)))));
        return start;
    }

    private Inbound inbound(LocalDate date, String weight) {
        return new Inbound(date, PLOT, CROP, null, new BigDecimal(weight));
    }
}
