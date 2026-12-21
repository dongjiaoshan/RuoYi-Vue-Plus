package org.dromara.djs.plant.pick.service.impl;

import cn.hutool.core.collection.CollUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.djs.common.image.service.ImageUrlResolver;
import org.dromara.djs.plant.common.domain.vo.DateWindowStatusStatVo;
import org.dromara.djs.plant.common.util.DateWindowStatusCalculator;
import org.dromara.djs.plant.crop.domain.CropInfo;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.pick.domain.bo.PickAdjustBatchBo;
import org.dromara.djs.plant.pick.domain.bo.PickDetailAdjustBo;
import org.dromara.djs.plant.pick.domain.bo.PickSetScheduleBo;
import org.dromara.djs.plant.pick.domain.bo.PickToggleActivityBo;
import org.dromara.djs.plant.pick.domain.query.PickPlanQuery;
import org.dromara.djs.plant.pick.domain.vo.PickPlanGroupVo;
import org.dromara.djs.plant.pick.mapper.PickPlanMapper;
import org.dromara.djs.plant.pick.service.IPickPlanService;
import org.dromara.djs.plant.pick.util.PickStatusLabel;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.plan.domain.vo.PlantDetailsVo;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.dromara.djs.plant.plot.domain.PlotInfo;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.dromara.djs.plant.team.domain.PlantWorkTeam;
import org.dromara.djs.plant.team.mapper.PlantWorkTeamMapper;
import org.dromara.djs.plant.team.service.PlantTeamLinkService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Comparator;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 采摘计划 Service 实现（PLT-PLAN-002）。
 *
 * <p>核心职责（doc/10 §F-PLT-05）：</p>
 * <ol>
 *   <li>{@link #listByCrop(PickPlanQuery)}：admin 列表，按作物聚合 plant_details（对齐原型按作物维度）</li>
 *   <li>{@link #listDetailsByPlanCrop(Long, Long)}：admin 调整页 step1，拉行</li>
 *   <li>{@link #adjustDetails(PickAdjustBatchBo)}：admin 调整页 step2，批量 UPDATE 4 时间字段 + is_pick + harvest_by</li>
 * </ol>
 *
 * <p>本 Service **不** extends DjsBaseServiceImpl（无独立主表 entity；纯查询 + UPDATE 操作 plant_details）。</p>
 *
 * @author djs
 * @since PLT-PLAN-002
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PickPlanServiceImpl implements IPickPlanService {

    private final PickPlanMapper pickPlanMapper;
    private final PlantDetailsMapper detailsMapper;
    private final CropInfoMapper cropMapper;
    private final PlotInfoMapper plotMapper;
    private final PlantWorkTeamMapper teamMapper;
    private final PlantTeamLinkService teamLinkService;
    private final ImageUrlResolver imageUrlResolver;

    /** 作物 L2 默认图统一走果蔬（IMG-LIB-001）。 */
    private static final String CROP_BELONG_TYPE = "vegetable";

    /** 字典 djs_pick_status：采摘中（实际已开采，begin_harvestdate 已回写）。 */
    private static final String HARVEST_STATUS_PICKING = "picking";

    /** 字典 djs_pick_status：采摘完成。 */
    private static final String HARVEST_STATUS_COMPLETED = "completed";

    @Override
    public List<PickPlanGroupVo> listByCrop(PickPlanQuery query) {
        PickPlanQuery q = (query == null) ? new PickPlanQuery() : query;
        List<PickPlanGroupVo> rows = aggregate(q);
        enrichCropImage(rows);
        fillPickStatus(rows);
        return filterByStatus(rows, q.getPickStatus());
    }

    @Override
    public DateWindowStatusStatVo statusStat(PickPlanQuery query) {
        // 统计忽略状态条件本身（选中一档后另外四档全 0 的版块没有意义），其余筛选照常生效；
        // 作物图不参与计数，跳过 enrichCropImage 省一次批量解析
        PickPlanQuery q = (query == null) ? new PickPlanQuery() : query;
        List<PickPlanGroupVo> rows = aggregate(q);
        fillPickStatus(rows);
        Map<String, Integer> counts = new HashMap<>();
        for (PickPlanGroupVo vo : rows) {
            if (vo.getPickStatus() != null) {
                counts.merge(vo.getPickStatus(), 1, Integer::sum);
            }
        }
        return DateWindowStatusStatVo.of(counts);
    }

    /** 列表 / 统计共用的聚合查询（状态是聚合后现算的派生值，不下推 SQL，故两处取的是同一批行）。 */
    private List<PickPlanGroupVo> aggregate(PickPlanQuery q) {
        List<PickPlanGroupVo> rows = pickPlanMapper.aggregateByCrop(
            currentTenantSafe(),
            LocalDate.now().getYear(),
            q.getCropId(),
            q.getCropName(),
            q.getHarvestStatus(),
            q.getBeginEarliest(),
            q.getEndEarliest()
        );
        return rows == null ? new ArrayList<>() : rows;
    }

    /**
     * 现算每行的采摘状态：状态码给前端查 i18n + 配色，中文名给导出直接写 Excel。
     *
     * <p>窗口 = 最早采摘日期（{@code MIN(earliest_harvestdate)}）→ 最晚采摘日期
     * （{@code MAX(last_harvestdate)}），判定与果蔬上市计划共用
     * {@link DateWindowStatusCalculator}（甲方两处给的是同一套 30/15 天五档规则）。</p>
     *
     * <p>整批共用同一个 {@code today}，避免同一次查询里跨零点导致相邻行按不同「当天」判定。</p>
     *
     * @param rows 待填充行（可空）
     */
    private void fillPickStatus(List<PickPlanGroupVo> rows) {
        if (CollUtil.isEmpty(rows)) {
            return;
        }
        LocalDate today = LocalDate.now();
        for (PickPlanGroupVo vo : rows) {
            String status = DateWindowStatusCalculator.resolve(vo.getPlanEarliest(), vo.getPlanLatest(), today);
            vo.setPickStatus(status);
            vo.setPickStatusName(PickStatusLabel.name(status));
        }
    }

    /**
     * 按状态码过滤已填好状态的行；条件为空时原样返回。
     *
     * <p>状态是现算的派生值、SQL 里没有这一列，所以过滤只能落在这里。本列表不分页，
     * 过滤后的行即全量结果，列表与导出共用同一条路径，两边口径天然一致。</p>
     *
     * @param rows   已经过 {@link #fillPickStatus} 的行
     * @param wanted 目标状态码（可空 = 不过滤）
     * @return 过滤后的行
     */
    private List<PickPlanGroupVo> filterByStatus(List<PickPlanGroupVo> rows, String wanted) {
        if (wanted == null || wanted.isBlank()) {
            return rows;
        }
        String code = wanted.trim();
        return rows.stream().filter(vo -> code.equals(vo.getPickStatus())).collect(Collectors.toList());
    }

    /** 作物主图：L1 image_oss_id → resolver 4 层兜底转 public URL，批量禁 N+1。 */
    private void enrichCropImage(List<PickPlanGroupVo> rows) {
        if (CollUtil.isEmpty(rows)) {
            return;
        }
        List<ImageUrlResolver.Item> items = rows.stream()
            .map(v -> new ImageUrlResolver.Item(v.getImageOssId(), CROP_BELONG_TYPE))
            .toList();
        List<String> urls = imageUrlResolver.resolveList(items);
        if (urls.size() == rows.size()) {
            for (int i = 0; i < rows.size(); i++) {
                rows.get(i).setCropImageUrl(urls.get(i));
            }
        }
    }

    @Override
    public List<PlantDetailsVo> listDetailsByPlanCrop(Long planId, Long cropId) {
        if (planId == null || cropId == null) {
            throw new ServiceException("planId / cropId 必填");
        }
        List<PlantDetailsVo> details = detailsMapper.selectVoList(
            buildDetailsQuery(planId, cropId));
        enrich(details);
        return details;
    }

    @Override
    public List<PlantDetailsVo> listDetailsByCrop(Long cropId) {
        if (cropId == null) {
            throw new ServiceException("cropId 必填");
        }
        List<PlantDetailsVo> details = detailsMapper.selectVoList(
            buildDetailsQuery(null, cropId));
        enrich(details);
        return details;
    }

    /**
     * 调整页拉行公共 query 片段：按 cropId 过滤（必），planId 可选（为空则跨计划聚合）。
     *
     * @param planId 计划 id（null = 不拼 planId 过滤，跨计划聚合）
     * @param cropId 作物 id（必填，调用方已校验）
     */
    private LambdaQueryWrapper<PlantDetails> buildDetailsQuery(Long planId, Long cropId) {
        return new LambdaQueryWrapper<PlantDetails>()
            .eq(planId != null, PlantDetails::getPlantId, planId)
            .eq(PlantDetails::getCropId, cropId)
            .orderByAsc(PlantDetails::getPlantMonth)
            .orderByAsc(PlantDetails::getPlantPeriod);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int adjustDetails(PickAdjustBatchBo bo) {
        if (bo == null || CollUtil.isEmpty(bo.getRows())) {
            return 0;
        }
        Set<Long> ids = bo.getRows().stream()
            .map(PickDetailAdjustBo::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return 0;
        }
        cropMapper.lockForPick(bo.getCropId());
        // 安全校验：所有 row.id 必须属于 (plantId, cropId)，并一次性取出现有行用于「发布必填」校验
        List<PlantDetails> owned = detailsMapper.selectList(
            new LambdaQueryWrapper<PlantDetails>()
                .in(PlantDetails::getId, ids)
                .eq(PlantDetails::getPlantId, bo.getPlantId())
                .eq(PlantDetails::getCropId, bo.getCropId())
                .last("FOR UPDATE"));
        if (owned.size() != ids.size()) {
            throw new ServiceException("调整行不全属于指定计划/作物，已拒绝（防越权）");
        }
        Map<Long, PlantDetails> ownedMap = owned.stream()
            .collect(Collectors.toMap(PlantDetails::getId, d -> d, (a, b) -> a));

        Long updateBy = currentUserIdSafe();
        Date now = new Date();
        int updated = 0;
        for (PickDetailAdjustBo row : bo.getRows().stream().sorted(Comparator.comparing(PickDetailAdjustBo::getId)).toList()) {
            if (row.getIsPick() != null && row.getIsPick() != 1 && row.getIsPick() != 2) {
                throw new ServiceException("is_pick 仅允许 1 或 2（明细 id=" + row.getId() + "）");
            }
            // D3：采摘班组发布必填（源头杜绝 mp 空 picker）。
            // 普通采收明细（effective is_pick=2）调整后必须有 harvest_by；游客采摘活动（is_pick=1）不强制。
            PlantDetails existing = ownedMap.get(row.getId());
            Integer effectiveIsPick = row.getIsPick() != null ? row.getIsPick()
                : (existing != null ? existing.getIsPick() : null);
            boolean switchedDuringPicking = row.getIsPick() != null
                && validateActivityChange(existing, row.getIsPick());
            Long effectiveHarvestBy = row.getHarvestBy() != null ? row.getHarvestBy()
                : (existing != null ? existing.getHarvestBy() : null);
            boolean isGuestPick = effectiveIsPick != null && effectiveIsPick == 1;
            if (!isGuestPick && effectiveHarvestBy == null) {
                throw new ServiceException("请指派采摘班组后再发布（明细 id=" + row.getId() + "）");
            }

            // 「设置采摘计划」modal：用户显式给定开始/结束采摘日期（earliest/last_harvestdate）。
            //   - 两端都给：直接采用（结束 ≥ 开始 校验）。
            //   - 只给开始：计划最晚按作物采摘周期窗口（创建时固化 = 原 last-earliest 天数）由最早派生重算。
            // admin 不接收实际采摘起止（begin/end_harvestdate）—— 那由小程序采收录入回写。
            LocalDate newEarliest = row.getEarliestHarvestdate();
            LocalDate newLast;
            if (row.getLastHarvestdate() != null) {
                newLast = row.getLastHarvestdate();
                LocalDate effEarliest = newEarliest != null ? newEarliest
                    : (existing != null ? existing.getEarliestHarvestdate() : null);
                if (effEarliest != null && newLast.isBefore(effEarliest)) {
                    throw new ServiceException("结束采摘日期不得早于开始采摘日期（明细 id=" + row.getId() + "）");
                }
            } else if (newEarliest != null) {
                long windowDays = 0L;
                if (existing != null && existing.getEarliestHarvestdate() != null && existing.getLastHarvestdate() != null) {
                    windowDays = java.time.temporal.ChronoUnit.DAYS.between(
                        existing.getEarliestHarvestdate(), existing.getLastHarvestdate());
                    if (windowDays < 0) {
                        windowDays = 0L;
                    }
                }
                newLast = newEarliest.plusDays(windowDays);
            } else {
                newLast = null;
            }

            updated += detailsMapper.update(null,
                Wrappers.<PlantDetails>update()
                    .eq("id", row.getId())
                    .eq("del_flag", "0")
                    .set(newEarliest != null, "earliest_harvestdate", newEarliest)
                    .set(newLast     != null, "last_harvestdate",     newLast)
                    .set(row.getIsPick()    != null, "is_pick",     row.getIsPick())
                    .set(switchedDuringPicking, "activity_switched_at", LocalDateTime.now())
                    .set(switchedDuringPicking, "ordinary_yield_before_activity", existing.getActualYield() == null ? BigDecimal.ZERO : existing.getActualYield())
                    .set(row.getHarvestBy() != null, "harvest_by",  row.getHarvestBy())
                    .set("update_by", updateBy)
                    .set("update_time", now));
        }
        return updated;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int setSchedule(PickSetScheduleBo bo) {
        PlantDetails existing = detailsMapper.selectOne(
            new LambdaQueryWrapper<PlantDetails>()
                .eq(PlantDetails::getId, bo.getId())
                .eq(PlantDetails::getDelFlag, "0"));
        if (existing == null) {
            throw new ServiceException("采摘明细不存在或已删除（id=" + bo.getId() + "）");
        }

        // 采摘状态门控（甲方 2026-09-21）：
        //   待开始 pending / 延期 delayed —— 计划最早、最晚采摘日期都可改；
        //   采摘中   picking   —— 实际开始采摘日期（begin_harvestdate）已回写落库，此时再改计划最早采摘日期会让
        //                        「计划最早」晚于「实际已开采」而自相矛盾，故只放行计划最晚采摘日期；
        //   采摘完成 completed —— 整行锁定。
        // 前端已按状态禁用对应控件，此处是防「页面未刷新 / 绕过页面直接打 API」的后端兜底。
        String hs = existing.getHarvestStatus();
        if (HARVEST_STATUS_COMPLETED.equals(hs)) {
            throw new ServiceException("地块【" + plotLabel(existing) + "】已采摘完成，不能设置采摘计划");
        }
        if (HARVEST_STATUS_PICKING.equals(hs)
            && !Objects.equals(bo.getEarliestHarvestdate(), existing.getEarliestHarvestdate())) {
            throw new ServiceException("地块【" + plotLabel(existing) + "】已开始采摘，最早采摘日期不可再改，只能调整最晚采摘日期");
        }

        // 「设置采摘计划」：用户显式给定开始（必填）/ 结束采摘日期（earliest/last_harvestdate）。
        //   - 两端都给：直接采用（结束 ≥ 开始 校验）。
        //   - 只给开始：计划最晚按作物采摘周期窗口（创建时固化 = 原 last-earliest 天数）由最早派生重算。
        LocalDate newEarliest = bo.getEarliestHarvestdate();
        LocalDate newLast;
        if (bo.getLastHarvestdate() != null) {
            newLast = bo.getLastHarvestdate();
            if (newLast.isBefore(newEarliest)) {
                throw new ServiceException("结束采摘日期不得早于开始采摘日期（id=" + bo.getId() + "）");
            }
        } else {
            long windowDays = 0L;
            if (existing.getEarliestHarvestdate() != null && existing.getLastHarvestdate() != null) {
                windowDays = java.time.temporal.ChronoUnit.DAYS.between(
                    existing.getEarliestHarvestdate(), existing.getLastHarvestdate());
                if (windowDays < 0) {
                    windowDays = 0L;
                }
            }
            newLast = newEarliest.plusDays(windowDays);
        }

        return detailsMapper.update(null,
            Wrappers.<PlantDetails>update()
                .eq("id", bo.getId())
                .eq("del_flag", "0")
                .set("earliest_harvestdate", newEarliest)
                .set("last_harvestdate", newLast)
                .set("update_by", currentUserIdSafe())
                .set("update_time", new Date()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int toggleActivity(PickToggleActivityBo bo) {
        Integer isPick = bo.getIsPick();
        if (isPick != 1 && isPick != 2) {
            throw new ServiceException("is_pick 仅允许 1 或 2（id=" + bo.getId() + "）");
        }
        PlantDetails existing = detailsMapper.selectOne(
            new LambdaQueryWrapper<PlantDetails>()
                .eq(PlantDetails::getId, bo.getId())
                .eq(PlantDetails::getDelFlag, "0"));
        if (existing == null) {
            throw new ServiceException("采摘明细不存在或已删除（id=" + bo.getId() + "）");
        }

        cropMapper.lockForPick(existing.getCropId());
        existing = detailsMapper.selectOne(new LambdaQueryWrapper<PlantDetails>()
            .eq(PlantDetails::getId, bo.getId()).last("FOR UPDATE"));
        if (existing == null) {
            throw new ServiceException("采摘明细不存在或已删除（id=" + bo.getId() + "）");
        }

        boolean switchedDuringPicking = validateActivityChange(existing, isPick);

        return detailsMapper.update(null,
            Wrappers.<PlantDetails>update()
                .eq("id", bo.getId())
                .eq("del_flag", "0")
                .set("is_pick", isPick)
                .set(switchedDuringPicking, "activity_switched_at", LocalDateTime.now())
                .set(switchedDuringPicking, "ordinary_yield_before_activity", existing.getActualYield() == null ? BigDecimal.ZERO : existing.getActualYield())
                .set("update_by", currentUserIdSafe())
                .set("update_time", new Date()));
    }

    /** 采摘中只允许普通地块单向转活动；重复提交不重写切换时间。 */
    private boolean validateActivityChange(PlantDetails existing, Integer isPick) {
        if (Objects.equals(existing.getIsPick(), isPick)) {
            return false;
        }
        String hs = existing.getHarvestStatus();
        boolean picking = HARVEST_STATUS_PICKING.equals(hs);
        if (HARVEST_STATUS_COMPLETED.equals(hs) || (picking && isPick == 2)) {
            String hsLabel = picking ? "采摘中" : "采摘完成";
            String op = isPick == 1 ? "设为采摘活动" : "取消采摘活动";
            throw new ServiceException("地块【" + plotLabel(existing) + "】已" + hsLabel + "，不能" + op);
        }
        return picking && isPick == 1;
    }

    // ============================================================
    // enrich：plot_name / crop_name / harvest_team_name 批量补
    // ============================================================
    private void enrich(List<PlantDetailsVo> details) {
        if (CollUtil.isEmpty(details)) {
            return;
        }
        Set<Long> plotIds = details.stream().map(PlantDetailsVo::getPlotId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> cropIds = details.stream().map(PlantDetailsVo::getCropId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> teamIds = new HashSet<>();
        details.forEach(d -> {
            if (d.getPlantBy() != null) { teamIds.add(d.getPlantBy()); }
            if (d.getHarvestBy() != null) { teamIds.add(d.getHarvestBy()); }
        });

        Map<Long, PlotInfo> plotMap = plotIds.isEmpty() ? Map.of()
            : plotMapper.selectByIds(plotIds).stream().collect(Collectors.toMap(PlotInfo::getId, p -> p, (a, b) -> a));
        Map<Long, String> cropMap = cropIds.isEmpty() ? Map.of()
            : cropMapper.selectByIds(cropIds).stream().collect(Collectors.toMap(CropInfo::getId, CropInfo::getCropName, (a, b) -> a));
        Map<Long, String> teamMap = teamIds.isEmpty() ? Map.of()
            : teamMapper.selectByIds(teamIds).stream().collect(Collectors.toMap(PlantWorkTeam::getId, PlantWorkTeam::getTeamName, (a, b) -> a));

        // 班组多选中间表 enrich（row72）：采摘计划明细复用种植计划范式，读 junction 全部班组名/id 展示
        // 全集（旧单列只存首值，故列表只显「一组」）；中间表空则回落旧单列兜底。
        Set<Long> detailIds = details.stream().map(PlantDetailsVo::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Map<String, List<String>>> namesMap = teamLinkService.detailTeamNames(detailIds);
        Map<Long, Map<String, List<Long>>> idsMap = teamLinkService.detailTeamIds(detailIds);

        for (PlantDetailsVo d : details) {
            PlotInfo plot = plotMap.get(d.getPlotId());
            if (plot != null) {
                d.setPlotName(plot.getPlotName());
                d.setPlotCode(plot.getPlotCode());
            }
            d.setCropName(cropMap.get(d.getCropId()));
            d.setPlantTeamName(d.getPlantBy() == null ? null : teamMap.get(d.getPlantBy()));
            d.setHarvestTeamName(d.getHarvestBy() == null ? null : teamMap.get(d.getHarvestBy()));

            Map<String, List<String>> roleNames = namesMap.getOrDefault(d.getId(), Map.of());
            Map<String, List<Long>> roleIds = idsMap.getOrDefault(d.getId(), Map.of());
            List<String> plantNames = roleNames.get(PlantTeamLinkService.ROLE_PLANT);
            List<String> harvestNames = roleNames.get(PlantTeamLinkService.ROLE_HARVEST);
            d.setPlantTeamNames(CollUtil.isNotEmpty(plantNames) ? plantNames
                : (d.getPlantTeamName() == null ? Collections.emptyList() : List.of(d.getPlantTeamName())));
            d.setHarvestTeamNames(CollUtil.isNotEmpty(harvestNames) ? harvestNames
                : (d.getHarvestTeamName() == null ? Collections.emptyList() : List.of(d.getHarvestTeamName())));
            List<Long> plantIds = roleIds.get(PlantTeamLinkService.ROLE_PLANT);
            List<Long> harvestIds = roleIds.get(PlantTeamLinkService.ROLE_HARVEST);
            d.setPlantByIds(CollUtil.isNotEmpty(plantIds) ? plantIds
                : (d.getPlantBy() == null ? Collections.emptyList() : List.of(d.getPlantBy())));
            d.setHarvestByIds(CollUtil.isNotEmpty(harvestIds) ? harvestIds
                : (d.getHarvestBy() == null ? Collections.emptyList() : List.of(d.getHarvestBy())));
            // 种植日期 = 实际开始种植日期（采摘计划详情列展示用）
            d.setPlantDate(d.getBeginActualdate());
            // row185：预计净产量 = max(0, 标准产量 − 灾害损失)，钳 0 防负（per-plot loss_yield 为本地块累计灾害损失）
            d.setNetExpectedYield(netExpectedYield(d.getExpectedYield(), d.getLossYield()));
        }
    }

    /**
     * 预计净产量口径（row185）：{@code max(0, expectedYield − lossYield)}。
     *
     * <p>expectedYield 缺失视为 0；lossYield 缺失视为 0；差值钳 0 防灾害>预计时出负。</p>
     */
    private BigDecimal netExpectedYield(BigDecimal expectedYield, BigDecimal lossYield) {
        BigDecimal exp = expectedYield == null ? BigDecimal.ZERO : expectedYield;
        BigDecimal loss = lossYield == null ? BigDecimal.ZERO : lossYield;
        BigDecimal net = exp.subtract(loss);
        return net.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : net;
    }

    private String currentTenantSafe() {
        try {
            String t = LoginHelper.getTenantId();
            return (t != null && !t.isBlank()) ? t : "1001";
        } catch (Exception e) {
            return "1001";
        }
    }

    /**
     * 明细行在报错文案里的地块称呼：优先地块名，查不到名字时退回 {@code id=<plotId>} 便于定位。
     */
    private String plotLabel(PlantDetails details) {
        PlotInfo plot = details.getPlotId() == null ? null : plotMapper.selectById(details.getPlotId());
        return (plot != null && plot.getPlotName() != null) ? plot.getPlotName() : ("id=" + details.getPlotId());
    }

    private Long currentUserIdSafe() {
        try {
            Long id = LoginHelper.getUserId();
            return id != null ? id : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }
}
