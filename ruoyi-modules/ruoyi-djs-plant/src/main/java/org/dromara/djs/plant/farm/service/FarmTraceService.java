package org.dromara.djs.plant.farm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.djs.plant.crop.domain.CropInfo;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.domain.query.FarmTraceQuery;
import org.dromara.djs.plant.farm.domain.vo.FarmTraceVo;
import org.dromara.djs.plant.farm.service.FarmCycleCalculator.Cycle;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.dromara.djs.plant.plot.domain.PlotInfo;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.dromara.djs.plant.team.domain.PlantWorkTeam;
import org.dromara.djs.plant.team.mapper.PlantWorkTeamMapper;
import org.dromara.djs.plant.team.service.PlantTeamLinkService;
import org.dromara.djs.plant.zone.domain.PlotZone;
import org.dromara.djs.plant.zone.mapper.PlotZoneMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FarmTraceService {

    private static final Comparator<TraceCycle> LIST_ORDER = Comparator
        .comparing((TraceCycle item) -> item.cycle().startDate()).thenComparing(item -> item.cycle().id()).reversed();

    private final FarmCycleService cycles;
    private final PlantDetailsMapper details;
    private final PlotInfoMapper plots;
    private final CropInfoMapper crops;
    private final PlotZoneMapper zones;
    private final PlantWorkTeamMapper teams;
    private final PlantTeamLinkService teamLinks;

    public List<FarmTraceVo.Row> list(FarmTraceQuery query) {
        return find(query).stream().map(TraceCycle::row).toList();
    }

    public List<FarmTraceVo.Detail> export(FarmTraceQuery query) {
        return withRecords(find(query));
    }

    public FarmTraceVo.Detail detail(Long id) {
        PlantDetails detail = details.selectById(id);
        if (detail == null || detail.getBeginActualdate() == null || detail.getPlotId() == null) {
            throw new ServiceException("农事追溯记录不存在");
        }
        List<TraceCycle> rows = resolve(plots.selectByIds(List.of(detail.getPlotId())), null, null).stream()
            .filter(item -> item.cycle().id().equals(id)).toList();
        if (rows.isEmpty()) {
            throw new ServiceException("农事追溯记录不存在");
        }
        return withRecords(rows).getFirst();
    }

    private List<TraceCycle> find(FarmTraceQuery query) {
        Map<Long, String> matchingCrops = null;
        Set<Long> matchingPlotIds = null;
        if (StringUtils.isNotBlank(query.getCropName())) {
            matchingCrops = crops.selectList(Wrappers.<CropInfo>lambdaQuery()
                    .like(CropInfo::getCropName, query.getCropName()))
                .stream().collect(Collectors.toMap(CropInfo::getId, CropInfo::getCropName));
            if (matchingCrops.isEmpty()) {
                return List.of();
            }
            matchingPlotIds = details.selectList(Wrappers.<PlantDetails>lambdaQuery()
                    .select(PlantDetails::getPlotId)
                    .in(PlantDetails::getCropId, matchingCrops.keySet())
                    .isNotNull(PlantDetails::getBeginActualdate))
                .stream().map(PlantDetails::getPlotId).filter(Objects::nonNull).collect(Collectors.toSet());
            if (matchingPlotIds.isEmpty()) {
                return List.of();
            }
        }
        List<PlotInfo> selected = plots.selectList(Wrappers.<PlotInfo>lambdaQuery()
            .in(matchingPlotIds != null, PlotInfo::getId, matchingPlotIds)
            .eq(query.getZoneId() != null, PlotInfo::getZoneId, query.getZoneId())
            .like(StringUtils.isNotBlank(query.getPlotCode()), PlotInfo::getPlotCode, query.getPlotCode())
            .like(StringUtils.isNotBlank(query.getPlotName()), PlotInfo::getPlotName, query.getPlotName()));
        return resolve(selected, matchingCrops, query);
    }

    private List<TraceCycle> resolve(List<PlotInfo> selected, Map<Long, String> matchingCrops, FarmTraceQuery query) {
        Map<Long, List<Cycle>> byPlot = cycles.load(selected.stream().map(PlotInfo::getId).toList(), null);
        if (byPlot.isEmpty()) {
            return List.of();
        }
        Set<Long> zoneIds = selected.stream().map(PlotInfo::getZoneId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> zoneNames = zoneIds.isEmpty() ? Map.of() : zones.selectByIds(zoneIds).stream()
            .collect(Collectors.toMap(PlotZone::getId, PlotZone::getZoneName));
        Map<Long, String> cropNames = matchingCrops == null ? cropNames(byPlot.values()) : matchingCrops;
        return selected.stream().flatMap(plot -> byPlot.getOrDefault(plot.getId(), List.of()).stream()
                .filter(cycle -> matchingCrops == null || matchingCrops.containsKey(cycle.detail().getCropId()))
                .filter(cycle -> query == null
                    || (within(cycle.startDate(), query.getStartDateBegin(), query.getStartDateEnd())
                    && within(cycle.endDate(), query.getEndDateBegin(), query.getEndDateEnd())))
                .map(cycle -> new TraceCycle(cycle, plot,
                    plot.getZoneId() == null ? null : zoneNames.get(plot.getZoneId()),
                    cycle.detail().getCropId() == null ? null : cropNames.get(cycle.detail().getCropId()))))
            .sorted(LIST_ORDER).toList();
    }

    private Map<Long, String> cropNames(Collection<List<Cycle>> byPlot) {
        Set<Long> ids = byPlot.stream().flatMap(List::stream).map(cycle -> cycle.detail().getCropId())
            .filter(Objects::nonNull).collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of() : crops.selectByIds(ids).stream()
            .collect(Collectors.toMap(CropInfo::getId, CropInfo::getCropName));
    }

    private boolean within(LocalDate date, LocalDate from, LocalDate to) {
        return (from == null && to == null)
            || (date != null && (from == null || !date.isBefore(from)) && (to == null || !date.isAfter(to)));
    }

    private List<FarmTraceVo.Detail> withRecords(List<TraceCycle> rows) {
        List<FarmRecords> allRecords = rows.stream().flatMap(item -> item.cycle().records().stream()).toList();
        Map<Long, List<String>> linked = teamLinks.farmTeamNames(allRecords.stream().map(FarmRecords::getId).toList());
        Set<Long> fallbackIds = allRecords.stream().filter(row -> !linked.containsKey(row.getId()))
            .map(FarmRecords::getFarmBy).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> fallback = fallbackIds.isEmpty() ? Map.of() : teams.selectByIds(fallbackIds).stream()
            .collect(Collectors.toMap(PlantWorkTeam::getId, PlantWorkTeam::getTeamName));
        return rows.stream().map(item -> {
            var cycle = item.cycle();
            var records = cycle.records().stream().map(row -> {
                String team = row.getFarmBy() == null ? null : fallback.get(row.getFarmBy());
                return new FarmTraceVo.Record(row.getId(), row.getFarmDate(), row.getFarmType(), row.getRemark(),
                    linked.getOrDefault(row.getId(), team == null ? List.of() : List.of(team)));
            }).toList();
            return new FarmTraceVo.Detail(cycle.id(), item.zoneName(), item.plot().getPlotCode(),
                item.plot().getPlotName(), item.cropName(), cycle.startDate(), cycle.endDate(), records);
        }).toList();
    }

    private record TraceCycle(Cycle cycle, PlotInfo plot, String zoneName, String cropName) {
        private FarmTraceVo.Row row() {
            return new FarmTraceVo.Row(cycle.id(), zoneName, plot.getPlotCode(), plot.getPlotName(),
                cropName, cycle.startDate(), cycle.endDate());
        }
    }
}
