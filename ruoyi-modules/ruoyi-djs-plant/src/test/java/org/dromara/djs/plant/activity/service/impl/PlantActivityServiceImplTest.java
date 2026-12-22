package org.dromara.djs.plant.activity.service.impl;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.djs.plant.activity.domain.PlantActivity;
import org.dromara.djs.plant.activity.domain.PlantActivityAllocation;
import org.dromara.djs.plant.activity.domain.bo.PickActivityRecordBo;
import org.dromara.djs.plant.activity.mapper.PlantActivityAllocationMapper;
import org.dromara.djs.plant.activity.mapper.PlantActivityMapper;
import org.dromara.djs.plant.activity.service.IPlantActivityService.PickPlot;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.dromara.djs.plant.team.service.PlantTeamLinkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
class PlantActivityServiceImplTest {

    private static final String TENANT = "1001";

    @Mock
    private PlantActivityMapper activityMapper;
    @Mock
    private CropInfoMapper cropMapper;
    @Mock
    private PlantDetailsMapper detailsMapper;
    @Mock
    private PlantActivityAllocationMapper allocationMapper;
    @Mock
    private PlantTeamLinkService teamLinkService;

    private PlantActivityServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PlantActivityServiceImpl(activityMapper, cropMapper, detailsMapper, allocationMapper, teamLinkService);
    }

    @Test
    void saleStoresOneActivityAndAssignsRemainderToLastDetail() {
        preparePlots();
        when(detailsMapper.addActivityYield(eq(TENANT), any(), any(), eq(88L))).thenReturn(1);

        assertThat(service.recordPickActivity(activity("sale", "10.001"))).isEqualTo(20L);

        var ordered = inOrder(cropMapper, detailsMapper, activityMapper);
        ordered.verify(cropMapper).lockForPick(10L);
        ordered.verify(detailsMapper).selectActivePickPlots(TENANT, 10L, true);
        var activity = ArgumentCaptor.forClass(PlantActivity.class);
        ordered.verify(activityMapper).insert(activity.capture());
        assertThat(activity.getValue().getPickWeight()).isEqualByComparingTo("10.001");
        assertThat(activity.getValue().getPlotId()).isNull();
        assertThat(activity.getValue().getProductId()).isEqualTo(77L);
        assertThat(activity.getValue().getPerfPercent()).isZero();

        var snapshots = ArgumentCaptor.forClass(PlantActivityAllocation.class);
        verify(allocationMapper, times(3)).insert(snapshots.capture());
        assertThat(snapshots.getAllValues()).extracting(PlantActivityAllocation::getPlantDetailId)
            .containsExactly(91L, 92L, 93L);
        assertThat(snapshots.getAllValues()).extracting(PlantActivityAllocation::getAllocatedWeight)
            .containsExactly(new BigDecimal("3.333"), new BigDecimal("3.333"), new BigDecimal("3.335"));
        verify(teamLinkService).syncActivityTeams(20L, List.of(1L, 2L));
    }

    @Test
    void freshKeepsSourcePlotAndSnapshotsZeroShares() {
        preparePlots();
        when(detailsMapper.addActivityYield(TENANT, 93L, new BigDecimal("0.002"), 88L)).thenReturn(1);
        PickActivityRecordBo bo = activity("veg_fresh", "0.002");
        bo.setPlotId(8L);

        service.recordPickActivity(bo);

        var activity = ArgumentCaptor.forClass(PlantActivity.class);
        verify(activityMapper).insert(activity.capture());
        assertThat(activity.getValue().getPlotId()).isEqualTo(8L);
        verify(detailsMapper, times(1)).addActivityYield(eq(TENANT), any(), any(), eq(88L));
        var snapshots = ArgumentCaptor.forClass(PlantActivityAllocation.class);
        verify(allocationMapper, times(3)).insert(snapshots.capture());
        assertThat(snapshots.getAllValues()).extracting(PlantActivityAllocation::getAllocatedWeight)
            .containsExactly(new BigDecimal("0.000"), new BigDecimal("0.000"), new BigDecimal("0.002"));
    }

    @Test
    void workbenchFreshAllocatesOnlyToSelectedDetail() {
        preparePlots();
        when(detailsMapper.addActivityYield(TENANT, 92L, new BigDecimal("6.002"), 88L)).thenReturn(1);
        PickActivityRecordBo bo = activity("veg_fresh", "6.002");
        bo.setPlotId(8L);
        bo.setPlantDetailId(92L);

        service.recordPickActivity(bo);

        verify(detailsMapper, times(1)).addActivityYield(eq(TENANT), any(), any(), eq(88L));
        var snapshot = ArgumentCaptor.forClass(PlantActivityAllocation.class);
        verify(allocationMapper).insert(snapshot.capture());
        assertThat(snapshot.getValue().getPlantDetailId()).isEqualTo(92L);
        assertThat(snapshot.getValue().getAllocatedWeight()).isEqualByComparingTo("6.002");
    }

    @Test
    void noActivePlotRejectsBeforeWrites() {
        assertThatThrownBy(() -> service.recordPickActivity(activity("sale", "10.001")))
            .isInstanceOf(ServiceException.class).hasMessage("该作物没有采摘中的活动地块");
        verifyNoInteractions(activityMapper, allocationMapper, teamLinkService);
    }

    @Test
    void duplicatePlotRejectsBeforeWrites() {
        when(detailsMapper.selectActivePickPlots(TENANT, 10L, true))
            .thenReturn(List.of(new PickPlot(91L, 7L, "P07"), new PickPlot(92L, 7L, "P07")));
        assertThatThrownBy(() -> service.recordPickActivity(activity("sale", "10.001")))
            .isInstanceOf(ServiceException.class).hasMessageContaining("P07");
        verifyNoInteractions(activityMapper, allocationMapper, teamLinkService);
    }

    private void preparePlots() {
        when(detailsMapper.selectActivePickPlots(TENANT, 10L, true)).thenReturn(List.of(
            new PickPlot(91L, 7L, "P07"), new PickPlot(92L, 8L, "P08"), new PickPlot(93L, 9L, "P09")));
        when(activityMapper.insert(any(PlantActivity.class))).thenAnswer(call -> {
            call.getArgument(0, PlantActivity.class).setId(20L);
            return 1;
        });
    }

    private PickActivityRecordBo activity(String dest, String kg) {
        PickActivityRecordBo bo = new PickActivityRecordBo();
        bo.setCropId(10L);
        bo.setActivityDate(LocalDate.of(2026, 6, 30));
        bo.setPickWeight(new BigDecimal(kg));
        bo.setPickDest(dest);
        bo.setRecorderId(88L);
        bo.setProductId(77L);
        bo.setPerfPercent(0);
        bo.setTeamIds(List.of(1L, 2L));
        return bo;
    }
}
