package org.dromara.djs.plant.farm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.mapper.FarmRecordsMapper;
import org.dromara.djs.plant.farm.service.FarmCycleCalculator.Cycle;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FarmCycleService {

    private final PlantDetailsMapper details;
    private final FarmRecordsMapper records;

    /**
     * 所有相邻茬及其农事一起读取，供追溯和首日采收计算。
     * 完整实体查询同时取得明细的 rotated_at 和农事继承的 create_time，用于匹配老退茬单。
     */
    public Map<Long, List<Cycle>> load(Collection<Long> plotIds, String tenantId) {
        if (plotIds.isEmpty()) {
            return Map.of();
        }
        List<PlantDetails> detailRows = details.selectList(Wrappers.<PlantDetails>lambdaQuery()
            .in(PlantDetails::getPlotId, plotIds)
            .eq(tenantId != null, PlantDetails::getTenantId, tenantId)
            .isNotNull(PlantDetails::getBeginActualdate));
        if (detailRows.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<PlantDetails>> byPlot = detailRows.stream().collect(Collectors.groupingBy(PlantDetails::getPlotId));
        Map<Long, List<FarmRecords>> farmByPlot = records.selectList(Wrappers.<FarmRecords>lambdaQuery()
                .in(FarmRecords::getPlotId, byPlot.keySet())
                .eq(tenantId != null, FarmRecords::getTenantId, tenantId))
            .stream().collect(Collectors.groupingBy(FarmRecords::getPlotId));
        Map<Long, List<Cycle>> result = new LinkedHashMap<>();
        byPlot.forEach((plotId, rows) -> result.put(plotId,
            FarmCycleCalculator.calculate(rows, farmByPlot.getOrDefault(plotId, List.of()))));
        return result;
    }

    /** 按采摘日确定公开追溯码的种植茬，作物范围由该批的来源决定。 */
    public Cycle findForHarvestBatch(String tenantId, Long plotId, List<Long> cropIds, LocalDate batchDate) {
        if (batchDate == null || plotId == null) {
            return null;
        }
        List<Cycle> candidates = load(List.of(plotId), tenantId).getOrDefault(plotId, List.of()).stream()
            .filter(cycle -> cropIds.isEmpty()
                || (cycle.detail().getCropId() != null && cropIds.contains(cycle.detail().getCropId())))
            .toList();
        return candidates.stream()
            .filter(cycle -> hasStartedHarvest(cycle, batchDate))
            .max(Comparator.comparing(Cycle::startDate).thenComparing(Cycle::occupiedOn).thenComparing(Cycle::id))
            .orElseGet(() -> cropIds.isEmpty() ? null : candidates.reversed().stream()
                .filter(cycle -> !cycle.occupiedOn().isAfter(batchDate))
                .findFirst().orElse(null));
    }

    private boolean hasStartedHarvest(Cycle cycle, LocalDate batchDate) {
        LocalDate beginHarvest = cycle.detail().getBeginHarvestdate();
        return (beginHarvest != null && !beginHarvest.isAfter(batchDate))
            || cycle.records().stream().anyMatch(row -> FarmLifecycleRecordService.HARVEST_START.equals(row.getFarmType())
                && !row.getFarmDate().isAfter(batchDate));
    }
}
