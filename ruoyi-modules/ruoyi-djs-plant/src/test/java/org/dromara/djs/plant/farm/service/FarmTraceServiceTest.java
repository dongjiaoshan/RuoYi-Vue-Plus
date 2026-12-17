package org.dromara.djs.plant.farm.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.djs.plant.crop.domain.CropInfo;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.domain.query.FarmTraceQuery;
import org.dromara.djs.plant.farm.domain.vo.FarmTraceVo;
import org.dromara.djs.plant.farm.mapper.FarmRecordsMapper;
import org.dromara.djs.plant.farm.service.FarmCycleCalculator.Cycle;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.dromara.djs.plant.plot.domain.PlotInfo;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.dromara.djs.plant.team.mapper.PlantWorkTeamMapper;
import org.dromara.djs.plant.team.service.PlantTeamLinkService;
import org.dromara.djs.plant.zone.domain.PlotZone;
import org.dromara.djs.plant.zone.mapper.PlotZoneMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
class FarmTraceServiceTest {

    private static final LocalDate DATE = LocalDate.of(2026, 6, 10);

    @Mock private PlantDetailsMapper details;
    @Mock private FarmRecordsMapper records;
    @Mock private PlotInfoMapper plots;
    @Mock private CropInfoMapper crops;
    @Mock private PlotZoneMapper zones;
    @Mock private PlantWorkTeamMapper teams;
    @Mock private PlantTeamLinkService links;

    @BeforeAll
    static void initPlantDetailsLambdaCache() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        assistant.setCurrentNamespace("test");
        TableInfoHelper.initTableInfo(assistant, PlantDetails.class);
    }

    @Test
    void cropSearchKeepsOtherCropsForTheCycleWindowAndBuildsExportRows() {
        PlantDetails previous = detail(1, 10, DATE.minusDays(10));
        PlantDetails current = detail(2, 20, DATE.plusDays(3));
        PlotInfo plot = new PlotInfo();
        plot.setId(9L);
        plot.setZoneId(7L);
        plot.setPlotCode("P09");
        plot.setPlotName("九号地");
        PlotZone zone = new PlotZone();
        zone.setId(7L);
        zone.setZoneName("东区");
        CropInfo crop = new CropInfo();
        crop.setId(20L);
        crop.setCropName("番茄");
        when(crops.selectList(any())).thenReturn(List.of(crop));
        when(details.selectList(any())).thenReturn(List.of(current), List.of(previous, current));
        when(plots.selectList(any())).thenReturn(List.of(plot));
        when(zones.selectByIds(java.util.Set.of(7L))).thenReturn(List.of(zone));
        when(records.selectList(any())).thenReturn(List.of(
            farm(10, "tillage_break", DATE.minusDays(1), null),
            farm(11, "rotation", DATE, 1L),
            farm(12, "tillage_prepare", DATE, null)));
        when(links.farmTeamNames(List.of(12L))).thenReturn(Map.of(12L, List.of("甲组", "乙组")));
        FarmTraceQuery query = new FarmTraceQuery();
        query.setCropName("番");
        query.setStartDateBegin(DATE);
        query.setStartDateEnd(DATE);
        var service = new FarmTraceService(new FarmCycleService(details, records), details, plots, crops, zones, teams, links);

        assertThat(service.export(query)).singleElement().satisfies(cycle -> {
            assertThat(cycle.cycleId()).isEqualTo(2L);
            assertThat(cycle.zoneName()).isEqualTo("东区");
            assertThat(cycle.startDate()).isEqualTo(DATE);
            assertThat(cycle.endDate()).isNull();
            assertThat(cycle.records()).containsExactly(new FarmTraceVo.Record(12L, DATE, "tillage_prepare",
                null, List.of("甲组", "乙组")));
        });
        verify(details, times(2)).selectList(any());
        verify(records).selectList(any());
    }

    @Test
    void findForHarvestBatchFallsBackToLatestOccupancyInKnownCropSet() {
        PlantDetails older = detail(1, 10, DATE.minusDays(10));
        PlantDetails latestMatch = detail(2, 10, DATE);
        PlantDetails otherCrop = detail(3, 20, DATE.plusDays(1));
        PlantDetails future = detail(4, 10, DATE.plusDays(5));
        when(details.selectList(any())).thenReturn(List.of(otherCrop, latestMatch, future, older));

        var service = new FarmCycleService(details, records);

        assertThat(service.findForHarvestBatch("1001", 9L, List.of(10L), DATE.plusDays(2)).id()).isEqualTo(2L);
        assertThat(service.findForHarvestBatch("1001", 9L, List.of(10L), DATE.minusDays(11))).isNull();
    }

    @Test
    void findForHarvestBatchPrefersLatestStartedCycleAndAcceptsEitherHarvestDateSource() {
        PlantDetails earlier = detail(1, 10, DATE.minusWeeks(4));
        earlier.setBeginHarvestdate(DATE.minusDays(2));
        PlantDetails harvesting = detail(2, 10, DATE.minusWeeks(2));
        PlantDetails notHarvesting = detail(3, 20, DATE.minusDays(5));
        notHarvesting.setBeginHarvestdate(DATE.plusDays(1));
        when(details.selectList(any())).thenReturn(List.of(notHarvesting, earlier, harvesting));
        when(records.selectList(any())).thenReturn(List.of(
            farm(41, "harvest_start", DATE, 2L),
            farm(42, "harvest_start", DATE.plusDays(1), 3L)));

        var service = new FarmCycleService(details, records);

        assertThat(service.findForHarvestBatch("1001", 9L, List.of(), DATE)).extracting(Cycle::id).isEqualTo(2L);
        assertThat(service.findForHarvestBatch("1001", 9L, List.of(), DATE.minusDays(1))).extracting(Cycle::id).isEqualTo(1L);
        assertThat(service.findForHarvestBatch("1001", 9L, List.of(), DATE.minusDays(3))).isNull();
        assertThat(service.findForHarvestBatch("1001", 9L, List.of(20L), DATE)).extracting(Cycle::id).isEqualTo(3L);
    }

    private PlantDetails detail(long id, long crop, LocalDate date) {
        PlantDetails detail = new PlantDetails();
        detail.setId(id);
        detail.setPlotId(9L);
        detail.setCropId(crop);
        detail.setBeginActualdate(date);
        return detail;
    }

    private FarmRecords farm(long id, String type, LocalDate date, Long detail) {
        FarmRecords row = new FarmRecords();
        row.setId(id);
        row.setPlotId(9L);
        row.setFarmType(type);
        row.setFarmDate(date);
        row.setPlantDetailId(detail);
        return row;
    }
}
