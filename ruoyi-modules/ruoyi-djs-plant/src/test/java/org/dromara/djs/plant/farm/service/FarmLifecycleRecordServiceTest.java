package org.dromara.djs.plant.farm.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.djs.common.encoder.BizCodeType;
import org.dromara.djs.common.encoder.IBizCodeGenerator;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.mapper.FarmRecordsMapper;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.dromara.djs.plant.team.service.PlantTeamLinkService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
class FarmLifecycleRecordServiceTest {

    @Mock private FarmRecordsMapper records;
    @Mock private IBizCodeGenerator codes;
    @Mock private PlantTeamLinkService teams;
    private FarmLifecycleRecordService service;

    @BeforeAll
    static void prepareLambdaColumns() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), FarmRecords.class);
    }

    @BeforeEach
    void setUp() {
        service = new FarmLifecycleRecordService(records,
            new FarmRecordFields(codes, mock(PlotInfoMapper.class), mock(CropInfoMapper.class)), teams);
    }

    @Test
    void recordCarriesDetailAndTeamIdsAndUsesGeneratedNumbers() {
        var detail = new PlantDetails();
        detail.setId(8L);
        detail.setPlotId(21L);
        detail.setCropId(31L);
        detail.setPlantId(34L);
        when(codes.generate(BizCodeType.FARM_RECORD_NO, Map.of())).thenReturn("FR202606100001", "FR202606100002");
        when(records.insert(any(FarmRecords.class))).thenAnswer(invocation -> {
            FarmRecords row = invocation.getArgument(0);
            row.setId("sowing".equals(row.getFarmType()) ? 100L : 101L);
            return 1;
        });
        LocalDate date = LocalDate.of(2026, 6, 10);

        service.record(detail, "sowing", date.minusDays(3), List.of(5L, 6L), null, null);
        service.record(detail, "planting", date, List.of(5L, 6L), null, null);

        var capture = ArgumentCaptor.forClass(FarmRecords.class);
        verify(records, times(2)).insert(capture.capture());
        assertThat(capture.getAllValues()).extracting(FarmRecords::getRecordNo)
            .containsExactly("FR202606100001", "FR202606100002");
        assertThat(capture.getAllValues()).allSatisfy(row -> {
            assertThat(row.getPlantDetailId()).isEqualTo(8L);
            assertThat(row.getFarmBy()).isEqualTo(5L);
        });
        verify(teams).insertFarmTeams(100L, List.of(5L, 6L));
        verify(teams).insertFarmTeams(101L, List.of(5L, 6L));
    }

    @Test
    void adjustingTwoDatesProtectsSowingAndUpdatesBothTeamLinks() {
        var sowing = row(12, "sowing", 5);
        var planting = row(13, "transplanting", 8);
        when(records.selectList(any())).thenReturn(List.of(sowing, planting));
        assertThatThrownBy(() -> service.adjustPlanting(8L, LocalDate.of(2026, 6, 4), List.of(5L)))
            .isInstanceOf(ServiceException.class).hasMessage("种植日期不能早于播种日期");
        verify(records, never()).update(isNull(), any());

        service.adjustPlanting(8L, LocalDate.of(2026, 6, 6), List.of(7L, 8L));

        var updates = updates(2);
        assertThat(updates.get(0).getSqlSet()).contains("farm_by").doesNotContain("farm_date");
        assertThat(updates.get(1).getSqlSet()).contains("farm_date", "farm_by");
        verify(teams).syncFarmTeams(12L, List.of(7L, 8L));
        verify(teams).syncFarmTeams(13L, List.of(7L, 8L));
    }

    @Test
    void adjustingNurseryDateMovesSowingAndRevertSoftDeletesRecordsAndLinks() {
        var sowing = row(12, "sowing", 5);
        when(records.selectList(any())).thenReturn(List.of(sowing));
        service.adjustPlanting(8L, LocalDate.of(2026, 6, 4), null);
        service.removePlanting(8L);

        var updates = updates(2);
        assertThat(updates.get(0).getSqlSet()).contains("farm_date").doesNotContain("farm_by");
        assertThat(updates.get(1).getSqlSet()).contains("del_flag", "del_unique");
        verify(teams).retireFarmTeams(eq(12L));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private List<LambdaUpdateWrapper> updates(int count) {
        var result = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(records, times(count)).update(isNull(), result.capture());
        return result.getAllValues();
    }

    private FarmRecords row(long id, String type, int day) {
        var row = new FarmRecords();
        row.setId(id);
        row.setFarmType(type);
        row.setFarmDate(LocalDate.of(2026, 6, day));
        return row;
    }
}
