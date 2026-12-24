package org.dromara.djs.plant.activity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.djs.common.base.DjsBaseServiceImpl;
import org.dromara.djs.plant.activity.domain.PlantActivity;
import org.dromara.djs.plant.activity.domain.PlantActivityAllocation;
import org.dromara.djs.plant.activity.domain.bo.PickActivityRecordBo;
import org.dromara.djs.plant.activity.mapper.PlantActivityAllocationMapper;
import org.dromara.djs.plant.activity.mapper.PlantActivityMapper;
import org.dromara.djs.plant.activity.service.IPlantActivityService;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.team.service.PlantTeamLinkService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
public class PlantActivityServiceImpl extends DjsBaseServiceImpl<PlantActivityMapper, PlantActivity>
    implements IPlantActivityService {

    private final CropInfoMapper cropMapper;
    private final PlantDetailsMapper detailsMapper;
    private final PlantActivityAllocationMapper allocationMapper;
    private final PlantTeamLinkService teamLinkService;

    public PlantActivityServiceImpl(PlantActivityMapper baseMapper, CropInfoMapper cropMapper,
                                    PlantDetailsMapper detailsMapper, PlantActivityAllocationMapper allocationMapper,
                                    PlantTeamLinkService teamLinkService) {
        super(baseMapper);
        this.cropMapper = cropMapper;
        this.detailsMapper = detailsMapper;
        this.allocationMapper = allocationMapper;
        this.teamLinkService = teamLinkService;
    }

    @Override
    public List<PickPlot> listPickPlots(Long cropId) {
        return detailsMapper.selectActivePickPlots(CropInfoMapper.pickTenant(), cropId, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long finishActivityIntake(Long detailId) {
        String tenant = CropInfoMapper.pickTenant();
        PlantDetails candidate = detailsMapper.selectById(detailId);
        if (candidate == null || !tenant.equals(candidate.getTenantId())) {
            throw new ServiceException("该活动地块已不可录入，请刷新后重试");
        }
        cropMapper.lockForPick(candidate.getCropId());
        PlantDetails plot = detailsMapper.selectActivityIntakePlotForUpdate(tenant, detailId);
        if (plot == null) {
            throw new ServiceException("该活动地块已不可录入，请刷新后重试");
        }
        if (!"completed".equals(plot.getHarvestStatus())) {
            throw new ServiceException("请先完成地块采收操作");
        }
        if (plot.getActivityInFinishedAt() == null
            && detailsMapper.finishActivityIntake(tenant, detailId, LoginHelper.getUserId()) != 1) {
            throw new ServiceException("该活动地块已不可录入，请刷新后重试");
        }
        return detailId;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public Long recordPickActivity(PickActivityRecordBo bo) {
        String tenant = CropInfoMapper.pickTenant();
        cropMapper.lockForPick(bo.getCropId());
        List<PickPlot> plots = detailsMapper.selectActivePickPlots(tenant, bo.getCropId(), true);
        if (plots.isEmpty()) {
            throw new ServiceException("该作物没有采摘中的活动地块");
        }
        Set<Long> plotIds = new HashSet<>();
        for (PickPlot plot : plots) {
            if (!plotIds.add(plot.plotId())) {
                throw new ServiceException("地块 " + plot.plotCode() + " 存在多条采摘中的活动明细，请先处理冲突");
            }
        }
        boolean sale = "sale".equals(bo.getPickDest());
        if (bo.getPlantDetailId() != null && plots.stream().noneMatch(plot ->
            bo.getPlantDetailId().equals(plot.detailId()) && Objects.equals(bo.getPlotId(), plot.plotId()))) {
            throw new ServiceException("该活动地块已不可录入，请刷新后重试");
        }
        if (!sale && !plotIds.contains(bo.getPlotId())) {
            throw new ServiceException("请选择该作物采摘中的活动地块作为入库来源");
        }
        // 后台果蔬入库已指定种植明细：本笔实收按实际入库地块记账（V7-R143）。
        // 其余录入口仍按当前采摘活动地块分摊。
        if (!sale && bo.getPlantDetailId() != null) {
            plots = plots.stream().filter(plot -> bo.getPlantDetailId().equals(plot.detailId())).toList();
        }

        List<Long> teamIds = bo.isUseBatchHarvestTeams() ? batchHarvestTeams(tenant, bo) : bo.getTeamIds();
        BigDecimal weight = bo.getPickWeight();
        PlantActivity activity = new PlantActivity();
        activity.setCropId(bo.getCropId());
        activity.setActivityDate(bo.getActivityDate());
        activity.setDailyWeight(weight);
        activity.setPickWeight(weight);
        activity.setPickDest(bo.getPickDest());
        activity.setProductId(bo.getProductId());
        activity.setPlotId(sale ? null : bo.getPlotId());
        activity.setRecorderId(bo.getRecorderId());
        activity.setPerfPercent(bo.isUseBatchHarvestTeams() && bo.getPerfPercent() == null ? Integer.valueOf(100) : bo.getPerfPercent());
        baseMapper.insert(activity);
        teamLinkService.syncActivityTeams(activity.getId(), teamIds);

        int count = plots.size();
        BigDecimal share = weight.divide(BigDecimal.valueOf(count), 3, RoundingMode.DOWN);
        BigDecimal tail = weight.subtract(share.multiply(BigDecimal.valueOf(count - 1L)));
        for (int i = 0; i < count; i++) {
            PickPlot plot = plots.get(i);
            BigDecimal allocated = i == count - 1 ? tail : share;
            if (allocated.signum() > 0
                && detailsMapper.addActivityYield(tenant, plot.detailId(), allocated, bo.getRecorderId()) != 1) {
                throw new ServiceException("地块 " + plot.plotCode() + " 实收产量超过可记录范围");
            }
            PlantActivityAllocation snapshot = new PlantActivityAllocation();
            snapshot.setActivityId(activity.getId());
            snapshot.setPlantDetailId(plot.detailId());
            snapshot.setPlotId(plot.plotId());
            snapshot.setPlotCode(plot.plotCode());
            snapshot.setAllocatedWeight(allocated);
            allocationMapper.insert(snapshot);
        }
        return activity.getId();
    }

    private List<Long> batchHarvestTeams(String tenant, PickActivityRecordBo bo) {
        Set<Long> teams = new LinkedHashSet<>(
            detailsMapper.selectPickBatchHarvestTeamsForUpdate(tenant, bo.getCropId(), bo.getActivityDate()));
        if (teams.isEmpty()) {
            throw new ServiceException("该作物没有可用的采收班组，请先在采摘活动里配置");
        }
        return List.copyOf(teams);
    }

    @Override
    public List<PlantActivity> listRecords(Long cropId, LocalDate begin, LocalDate end) {
        return baseMapper.selectList(new LambdaQueryWrapper<PlantActivity>()
            .eq(cropId != null, PlantActivity::getCropId, cropId)
            .ge(begin != null, PlantActivity::getActivityDate, begin)
            .le(end != null, PlantActivity::getActivityDate, end)
            .orderByDesc(PlantActivity::getActivityDate)
            .orderByDesc(PlantActivity::getId));
    }
}
