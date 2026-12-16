package org.dromara.djs.plant.pick.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.djs.common.image.service.ImageUrlResolver;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.farm.service.FarmLifecycleRecordService;
import org.dromara.djs.plant.pick.domain.bo.PickSubmitBo;
import org.dromara.djs.plant.pick.event.PlantPickedEvent;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.dromara.djs.plant.plan.mapper.PlantPlanMapper;
import org.dromara.djs.plant.plot.domain.PlotInfo;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.dromara.djs.plant.plot.service.PlotIdleIntervalService;
import org.dromara.djs.plant.team.mapper.PlantWorkPeopleMapper;
import org.dromara.djs.plant.team.mapper.PlantWorkTeamMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link AppletPickServiceImpl} 采收录入单测（PLT-PICK-001）。
 *
 * <p>覆盖：</p>
 * <ul>
 *   <li>happy path（finish=false）：actual_yield 累加 + begin_harvestdate 回填 + harvest_status pending→picking + 不动 is_pick + INSERT 农事记录</li>
 *   <li>finish=true：harvest_status→completed + end_actualdate + average_yield 计算</li>
 *   <li>明细不存在 → ServiceException</li>
 *   <li>未指派班组（harvest_by=null）→ ServiceException（farm_records 追溯前置）</li>
 * </ul>
 *
 * @author djs
 * @since PLT-PICK-001
 */
@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AppletPickServiceImpl 采收录入单元测试")
class AppletPickServiceImplTest {

    @Mock
    private PlantDetailsMapper detailsMapper;
    @Mock
    private PlantPlanMapper planMapper;
    @Mock
    private PlotIdleIntervalService idleIntervals;
    @Mock
    private PlotInfoMapper plotMapper;
    @Mock
    private CropInfoMapper cropMapper;
    @Mock
    private PlantWorkTeamMapper teamMapper;
    @Mock
    private PlantWorkPeopleMapper peopleMapper;
    @Mock
    private FarmLifecycleRecordService lifecycleRecords;
    @Mock
    private org.dromara.djs.plant.farm.mapper.FarmRecordsMapper farmRecordsMapper;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private ImageUrlResolver imageUrlResolver;
    @Mock
    private org.dromara.djs.plant.team.service.PlantTeamLinkService teamLinkService;
    private AppletPickServiceImpl service;

    @BeforeAll
    static void initMpEntityCache() {
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(cfg, "");
        assistant.setCurrentNamespace("test");
        TableInfoHelper.initTableInfo(assistant, PlantDetails.class);
    }

    @BeforeEach
    void setUp() {
        // farmRecordsMapper（row267 预计产量扣灾害用）：默认返空 → 无灾害记录，预计产量保持原值
        service = new AppletPickServiceImpl(detailsMapper, planMapper, plotMapper, cropMapper, teamMapper, peopleMapper,
            lifecycleRecords, farmRecordsMapper, eventPublisher, imageUrlResolver, teamLinkService, idleIntervals);
    }

    private PlantDetails detailFixture() {
        PlantDetails d = new PlantDetails();
        d.setId(100L);
        d.setPlantId(10L);
        d.setPlotId(20L);
        d.setCropId(30L);
        d.setHarvestBy(40L);
        d.setHarvestStatus("pending");
        d.setIsPick(2);
        d.setPlotArea(new BigDecimal("10.00"));
        return d;
    }

    @Test
    @DisplayName("采收提交 happy(finish=false)：begin 回填 + pending→picking + 不动 is_pick + 无重量 + INSERT 农事")
    void submitPick_continue_happy() {
        PlantDetails d = detailFixture();
        when(detailsMapper.selectOne(any())).thenReturn(d);
        // SM-4：pending→picking 乐观 UPDATE 成功（affected=1 = 本次赢得首次激活）
        when(detailsMapper.update(isNull(), any())).thenReturn(1);

        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(100L);
        bo.setHarvestDate(LocalDate.of(2026, 6, 1));
        bo.setFinish(false);
        bo.setTeamId(55L);
        PlotInfo plot = new PlotInfo();
        plot.setId(20L);
        plot.setPlotStatus(1);
        when(plotMapper.selectById(20L)).thenReturn(plot);

        service.submitPick(bo);

        assertThat(plot.getPlotStatus()).isEqualTo(3);
        verify(plotMapper).updateById(plot);
        verify(idleIntervals).recordAfterPlotWrite(20L, bo.getHarvestDate(), "pick_submit");
        ArgumentCaptor<PlantDetails> cap = ArgumentCaptor.forClass(PlantDetails.class);
        verify(detailsMapper).updateById(cap.capture());
        PlantDetails saved = cap.getValue();
        // #3=a：采收 tab 不录重量，actual_yield 不被采收流程改动
        assertThat(saved.getActualYield()).isNull();
        assertThat(saved.getBeginHarvestdate()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(saved.getHarvestStatus()).isEqualTo("picking");
        assertThat(saved.getEndActualdate()).isNull();
        assertThat(saved.getIsPick()).isEqualTo(2);   // 决策①：不动 is_pick

        verify(lifecycleRecords).record(d, "harvest_start", bo.getHarvestDate(), List.of(55L), null, null);
    }

    @Test
    @DisplayName("采摘中提交完成：保留开采时间与累计重量，只写采摘完成")
    void submitPick_finish_keeps_begin() {
        PlantDetails d = detailFixture();
        d.setActualYield(new BigDecimal("30"));
        d.setHarvestStatus("picking");
        d.setBeginHarvestdate(LocalDate.of(2026, 5, 30));
        when(detailsMapper.selectOne(any())).thenReturn(d);
        // SM-4：行已 picking，pending→target 乐观 UPDATE 命不中（affected=0，非首次激活）
        when(detailsMapper.update(isNull(), any())).thenReturn(0);

        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(100L);
        bo.setHarvestDate(LocalDate.of(2026, 6, 1));

        bo.setFinish(true);
        service.submitPick(bo);

        ArgumentCaptor<PlantDetails> cap = ArgumentCaptor.forClass(PlantDetails.class);
        verify(detailsMapper).updateById(cap.capture());
        // 采收流程不改 actual_yield（仍为采摘活动管理累加的 30）
        assertThat(cap.getValue().getActualYield()).isEqualByComparingTo("30");
        // begin 已存在不覆盖
        assertThat(cap.getValue().getBeginHarvestdate()).isEqualTo(LocalDate.of(2026, 5, 30));
        verify(lifecycleRecords).record(d, "harvest_end", bo.getHarvestDate(), List.of(), null, null);
    }

    @Test
    @DisplayName("完成采收(finish=true)：completed + end_harvestdate=采收日 + average_yield=actual/plot_area（end_actualdate 归种植完成 finishPlant，采摘完成不写）")
    void submitPick_finish() {
        PlantDetails d = detailFixture();
        d.setActualYield(new BigDecimal("100"));   // 已由采摘活动管理累加
        when(detailsMapper.selectOne(any())).thenReturn(d);
        // SM-4：pending→completed（未开始直接完成）乐观 UPDATE 成功（affected=1 = 本次赢得首次激活）
        when(detailsMapper.update(isNull(), any())).thenReturn(1);

        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(100L);
        bo.setHarvestDate(LocalDate.of(2026, 6, 1));
        bo.setFinish(true);

        service.submitPick(bo);

        ArgumentCaptor<PlantDetails> cap = ArgumentCaptor.forClass(PlantDetails.class);
        verify(detailsMapper).updateById(cap.capture());
        PlantDetails saved = cap.getValue();
        assertThat(saved.getHarvestStatus()).isEqualTo("completed");
        // end_actualdate（种植实际结束）归种植完成 finishPlant 独占；采摘完成只写 end_harvestdate
        assertThat(saved.getEndActualdate()).isNull();
        assertThat(saved.getEndHarvestdate()).isEqualTo(LocalDate.of(2026, 6, 1));
        // 100 / 10.00 = 10.000
        assertThat(saved.getAverageYield()).isEqualByComparingTo("10.000");
        var writes = org.mockito.Mockito.inOrder(lifecycleRecords);
        writes.verify(lifecycleRecords).record(d, "harvest_start", bo.getHarvestDate(), List.of(), null, null);
        writes.verify(lifecycleRecords).record(d, "harvest_end", bo.getHarvestDate(), List.of(), null, null);
    }

    @Test
    @DisplayName("明细不存在 → ServiceException，不 INSERT 农事")
    void submitPick_detail_not_found() {
        when(detailsMapper.selectOne(any())).thenReturn(null);
        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(999L);
        bo.setHarvestDate(LocalDate.now());

        assertThatThrownBy(() -> service.submitPick(bo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("采摘明细不存在");
        verifyNoInteractions(lifecycleRecords);
    }

    @Test
    @DisplayName("采收提交传 teamId → farm_by 落采收班组，operator_user_id 留空（采收按班组记录）")
    void submitPick_team_to_farmBy() {
        PlantDetails d = detailFixture();   // harvestBy=40
        when(detailsMapper.selectOne(any())).thenReturn(d);
        // SM-4：pending→picking 乐观 UPDATE 成功
        when(detailsMapper.update(isNull(), any())).thenReturn(1);

        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(100L);
        bo.setHarvestDate(LocalDate.now());
        bo.setTeamId(88L);

        service.submitPick(bo);

        verify(lifecycleRecords).record(d, "harvest_start", bo.getHarvestDate(), List.of(88L), null, null);
    }

    // ============================================================
    // CROSS-FLOW-002 跨域事件发布点
    // ============================================================

    @Test
    @DisplayName("CROSS-FLOW-002 finish=true 且旧态非 completed → 发布 PlantPickedEvent 1 次")
    void submitPick_finish_publishesEvent() {
        PlantDetails d = detailFixture();   // harvestStatus=pending
        when(detailsMapper.selectOne(any())).thenReturn(d);
        // SM-4：pending→completed 乐观 UPDATE 成功（affected=1 = 本次赢得首次激活）→ 发事件
        when(detailsMapper.update(isNull(), any())).thenReturn(1);

        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(100L);
        bo.setHarvestDate(LocalDate.of(2026, 6, 1));
        bo.setFinish(true);

        service.submitPick(bo);

        verify(eventPublisher).publishEvent(any(PlantPickedEvent.class));
    }

    @Test
    @DisplayName("采摘中再次开始被拒绝且不写农事、不发布事件")
    void submitPick_continue_doesNotPublishEvent() {
        PlantDetails d = detailFixture();
        // 已处于采摘中：开始采摘时已发过事件，继续采收 pending→target 乐观 UPDATE 命不中（affected=0）不重发
        d.setHarvestStatus("picking");
        when(detailsMapper.selectOne(any())).thenReturn(d);
        when(detailsMapper.update(isNull(), any())).thenReturn(0);

        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(100L);
        bo.setHarvestDate(LocalDate.of(2026, 6, 1));
        bo.setFinish(false);

        assertThatThrownBy(() -> service.submitPick(bo)).hasMessageContaining("已开始采摘");
        verifyNoInteractions(lifecycleRecords);

        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    @DisplayName("已完成采摘不能再次提交")
    void submitPick_alreadyCompleted_doesNotPublishEvent() {
        PlantDetails d = detailFixture();
        d.setHarvestStatus("completed");   // 重复点完成，旧态已 completed
        d.setActualYield(new BigDecimal("80"));
        when(detailsMapper.selectOne(any())).thenReturn(d);
        // 行已 completed，pending→target 乐观 UPDATE 命不中（affected=0）→ 幂等不发事件
        when(detailsMapper.update(isNull(), any())).thenReturn(0);

        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(100L);
        bo.setHarvestDate(LocalDate.of(2026, 6, 1));
        bo.setFinish(true);

        assertThatThrownBy(() -> service.submitPick(bo)).hasMessageContaining("已完成采摘");
        verifyNoInteractions(lifecycleRecords);

        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void submitPickActivityDirectCompletionRecordsBothEvents() {
        PlantDetails detail = detailFixture();
        detail.setIsPick(1);
        when(detailsMapper.selectOne(any())).thenReturn(detail);
        when(detailsMapper.update(isNull(), any())).thenReturn(1);
        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(100L);
        bo.setFinish(true);
        bo.setHarvestDate(LocalDate.of(2026, 6, 1));
        bo.setTeamIds(List.of(8L, 9L));
        bo.setRemark("活动");
        service.submitPick(bo);
        var writes = org.mockito.Mockito.inOrder(lifecycleRecords);
        writes.verify(lifecycleRecords).record(detail, "harvest_start", bo.getHarvestDate(), List.of(8L, 9L), null, null);
        writes.verify(lifecycleRecords).record(detail, "harvest_end", bo.getHarvestDate(), List.of(8L, 9L), null, "活动");
        org.mockito.Mockito.verifyNoMoreInteractions(lifecycleRecords);
    }
    @Test
    void submitPickActivityDoesNotDuplicateStartOrCompletion() {
        PlantDetails detail = detailFixture();
        detail.setIsPick(1);
        detail.setHarvestStatus("picking");
        detail.setBeginHarvestdate(LocalDate.of(2026, 6, 1));
        when(detailsMapper.selectOne(any())).thenReturn(detail);
        PickSubmitBo bo = new PickSubmitBo();
        bo.setDetailId(detail.getId());
        bo.setHarvestDate(LocalDate.of(2026, 6, 2));

        service.submitPick(bo);
        verifyNoInteractions(lifecycleRecords);

        bo.setFinish(true);
        service.submitPick(bo);
        service.submitPick(bo);
        verify(lifecycleRecords).record(detail, "harvest_end", bo.getHarvestDate(), List.of(), null, null);
        org.mockito.Mockito.verifyNoMoreInteractions(lifecycleRecords);
    }

}
