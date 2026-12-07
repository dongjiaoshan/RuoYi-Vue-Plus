package org.dromara.djs.plant.indicator.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.common.job.DjsJobRunner;
import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.mapper.FarmRecordsMapper;
import org.dromara.djs.plant.farm.service.FarmCycleCalculator.Cycle;
import org.dromara.djs.plant.farm.service.FarmCycleService;
import org.dromara.djs.plant.farm.service.FarmLifecycleRecordService;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper;
import org.dromara.djs.plant.indicator.mapper.ProductionIndicatorSourceMapper.Inbound;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
@Slf4j
public class FirstHarvestRemarkService {

    private static final Pattern HARVEST_SUFFIX = Pattern.compile(
        "(?:[；;]\\s*)?首日采收\\s*[0-9]+(?:\\.[0-9]+)?\\s*KG\\s*$", Pattern.CASE_INSENSITIVE);

    private final FarmRecordsMapper records;
    private final FarmCycleService cycles;
    private final ProductionIndicatorSourceMapper indicators;

    /** 业务日收口后补全备注，并重算最近 30 个业务日开始的采摘。 */
    @Transactional(rollbackFor = Exception.class)
    public void refresh(LocalDate businessDay) {
        LocalDate day = businessDay == null
            ? LocalDate.now(ZoneId.of(ProductionIndicatorService.BUSINESS_ZONE)).minusDays(1) : businessDay;
        String currentTenant = TenantHelper.getTenantId();
        String tenantId = currentTenant == null || currentTenant.isBlank() ? DjsJobRunner.DEFAULT_TENANT : currentTenant;
        List<FarmRecords> starts = records.selectList(Wrappers.<FarmRecords>lambdaQuery()
            .eq(FarmRecords::getTenantId, tenantId)
            .eq(FarmRecords::getFarmType, FarmLifecycleRecordService.HARVEST_START)
            .isNotNull(FarmRecords::getPlantDetailId)
            .le(FarmRecords::getFarmDate, day)
            .and(w -> w.isNull(FarmRecords::getRemark).or().notLike(FarmRecords::getRemark, "首日采收")
                .or().ge(FarmRecords::getFarmDate, day.minusDays(29)))
            .orderByAsc(FarmRecords::getFarmDate, FarmRecords::getId));
        if (starts.isEmpty()) {
            return;
        }
        Map<Long, Cycle> byDetail = new HashMap<>();
        cycles.load(starts.stream().map(FarmRecords::getPlotId).filter(Objects::nonNull).distinct().toList(), tenantId)
            .values().forEach(plotCycles -> plotCycles.forEach(cycle -> byDetail.put(cycle.id(), cycle)));
        if (byDetail.isEmpty()) {
            return;
        }
        LocalDate from = starts.getFirst().getFarmDate();
        LocalDate until = day.plusDays(1);
        var direct = DockFirstInbound.match(indicators.selectDockDispatches(tenantId, until),
            indicators.selectDockReceipts(tenantId, until), from);
        Map<PlotCrop, TreeMap<LocalDate, BigDecimal>> weights = new HashMap<>();
        Stream.concat(indicators.selectInbound(tenantId, from, until).stream(),
                direct.stream().map(DockFirstInbound.Result::inbound))
            .filter(row -> row.plotId() != null && row.weight().signum() > 0)
            .forEach(row -> addWeight(weights, row));

        for (FarmRecords start : starts) {
            Cycle cycle = byDetail.get(start.getPlantDetailId());
            if (cycle == null) {
                continue;
            }
            BigDecimal weight = firstWeight(start.getFarmDate(), cycle, weights);
            String remark = withFirstWeight(start.getRemark(), weight);
            if (Objects.equals(remark, start.getRemark())) {
                continue;
            }
            if (remark != null && remark.codePointCount(0, remark.length()) > 500) {
                log.warn("首日采收备注超过500字，跳过：recordId={}", start.getId());
                continue;
            }
            records.updateFirstHarvestRemark(tenantId, start.getId(), start.getRemark(), remark);
        }
    }

    private void addWeight(Map<PlotCrop, TreeMap<LocalDate, BigDecimal>> weights, Inbound row) {
        weights.computeIfAbsent(new PlotCrop(row.plotId(), row.cropId()), ignored -> new TreeMap<>())
            .merge(row.date(), row.weight(), BigDecimal::add);
    }

    private BigDecimal firstWeight(LocalDate start, Cycle cycle,
                                   Map<PlotCrop, TreeMap<LocalDate, BigDecimal>> weights) {
        Long plotId = cycle.detail().getPlotId();
        Long cropId = cycle.detail().getCropId();
        var byDate = weights.get(new PlotCrop(plotId, cropId));
        var first = byDate == null ? null : byDate.ceilingEntry(start);
        // D-0153：同一时间地块只种一种作物，无作物的历史入库按地块和茬的日期范围归属。
        var legacyByDate = cropId == null ? null : weights.get(new PlotCrop(plotId, null));
        var firstLegacy = legacyByDate == null ? null : legacyByDate.ceilingEntry(start);
        if (firstLegacy != null) {
            if (first == null || firstLegacy.getKey().isBefore(first.getKey())) {
                first = firstLegacy;
            } else if (firstLegacy.getKey().equals(first.getKey())) {
                first = Map.entry(first.getKey(), first.getValue().add(firstLegacy.getValue()));
            }
        }
        if (first == null || (cycle.endDate() != null && first.getKey().isAfter(cycle.endDate()))
            || (cycle.nextOccupiedOn() != null && !first.getKey().isBefore(cycle.nextOccupiedOn()))) {
            return null;
        }
        return first.getValue();
    }

    private String withFirstWeight(String remark, BigDecimal weight) {
        if (weight == null && (remark == null || !HARVEST_SUFFIX.matcher(remark).find())) {
            return remark;
        }
        String original = remark == null ? "" : HARVEST_SUFFIX.matcher(remark).replaceFirst("");
        if (weight == null) {
            return original.isBlank() ? null : original;
        }
        String kg = weight.setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        return (original.isBlank() ? "" : original + "；") + "首日采收" + kg + "KG";
    }

    private record PlotCrop(Long plotId, Long cropId) {
    }
}
