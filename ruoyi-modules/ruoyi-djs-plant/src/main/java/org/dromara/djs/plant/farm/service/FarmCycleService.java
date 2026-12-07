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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

    public Cycle findForBatch(String tenantId, Long plotId, Long cropId, List<Long> sourceCropIds, LocalDate batchDate) {
        if (batchDate == null || plotId == null || (cropId == null && sourceCropIds.isEmpty())) {
            return null;
        }
        return load(List.of(plotId), tenantId).getOrDefault(plotId, List.of()).stream()
            .filter(cycle -> !cycle.occupiedOn().isAfter(batchDate))
            .filter(cycle -> cropId == null || Objects.equals(cropId, cycle.detail().getCropId()))
            .filter(cycle -> sourceCropIds.isEmpty() || sourceCropIds.contains(cycle.detail().getCropId()))
            .reduce((previous, latest) -> latest).orElse(null);
    }
}
