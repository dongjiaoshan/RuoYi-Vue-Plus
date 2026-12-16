package org.dromara.djs.plant.farm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.mapper.FarmRecordsMapper;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.team.service.PlantTeamLinkService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 种植与采摘流程留痕。由调用方持有明细行锁，与状态更新在同一事务内提交。 */
@Service
@RequiredArgsConstructor
public class FarmLifecycleRecordService {

    public static final String SOWING = "sowing";
    public static final String PLANTING = "planting";
    public static final String TRANSPLANTING = "transplanting";
    public static final String HARVEST_START = "harvest_start";
    public static final String HARVEST_END = "harvest_end";

    private final FarmRecordsMapper records;
    private final FarmRecordFields fields;
    private final PlantTeamLinkService teamLinks;

    public void record(PlantDetails detail, String type, LocalDate date, List<Long> teams,
                       String proofOssIds, String remark) {
        record(detail, type, date, teams, proofOssIds, remark, null);
    }

    public void record(PlantDetails detail, String type, LocalDate date, List<Long> teams,
                       String proofOssIds, String remark, Long operatorUserId) {
        FarmRecords row = new FarmRecords();
        fields.populate(row, type, detail.getPlotId(), detail.getCropId(), detail.getPlantId(),
            teams.isEmpty() ? null : teams.getFirst(), date, proofOssIds, remark);
        row.setPlantDetailId(Objects.requireNonNull(detail.getId()));
        row.setOperatorUserId(operatorUserId);
        records.insert(row);
        teamLinks.insertFarmTeams(row.getId(), teams);
    }

    public static boolean isPlantingType(String type) {
        return PLANTING.equals(type) || TRANSPLANTING.equals(type);
    }

    public void adjustPlanting(Long detailId, LocalDate date, List<Long> teams) {
        List<FarmRecords> rows = plantingRecords(detailId);
        boolean hasPlanting = rows.stream().anyMatch(row -> isPlantingType(row.getFarmType()));
        if (date != null && hasPlanting && rows.stream().anyMatch(row ->
            SOWING.equals(row.getFarmType()) && row.getFarmDate() != null && date.isBefore(row.getFarmDate()))) {
            throw new ServiceException("种植日期不能早于播种日期");
        }
        for (FarmRecords row : rows) {
            boolean updateDate = date != null && (!hasPlanting || isPlantingType(row.getFarmType()))
                && !date.equals(row.getFarmDate());
            if (updateDate || teams != null) {
                records.update(null, Wrappers.<FarmRecords>lambdaUpdate()
                    .eq(FarmRecords::getId, row.getId())
                    .set(updateDate, FarmRecords::getFarmDate, date)
                    .set(teams != null, FarmRecords::getFarmBy, teams == null || teams.isEmpty() ? null : teams.getFirst()));
                if (teams != null) {
                    teamLinks.syncFarmTeams(row.getId(), teams);
                }
            }
        }
    }

    public void removePlanting(Long detailId) {
        for (FarmRecords row : plantingRecords(detailId)) {
            records.update(null, Wrappers.<FarmRecords>lambdaUpdate()
                .eq(FarmRecords::getId, row.getId())
                .set(FarmRecords::getDelFlag, "1")
                .set(FarmRecords::getDelUnique, row.getId()));
            teamLinks.retireFarmTeams(row.getId());
        }
    }

    public Map<Long, FarmRecords> firstTransplants(Long planId, Long sourcePlotId, Long cropId, List<Long> targetIds) {
        List<FarmRecords> rows = records.selectList(Wrappers.<FarmRecords>lambdaQuery()
            .eq(FarmRecords::getFarmType, "transplant")
            .eq(FarmRecords::getPlantId, planId)
            .eq(FarmRecords::getPlotId, sourcePlotId)
            .eq(FarmRecords::getCropId, cropId)
            .in(FarmRecords::getTransplantPlot, targetIds)
            .isNotNull(FarmRecords::getFarmDate)
            .orderByAsc(FarmRecords::getFarmDate, FarmRecords::getId));
        Map<Long, FarmRecords> firstByTarget = new LinkedHashMap<>();
        rows.forEach(row -> firstByTarget.putIfAbsent(row.getTransplantPlot(), row));
        return firstByTarget;
    }

    private List<FarmRecords> plantingRecords(Long detailId) {
        return records.selectList(Wrappers.<FarmRecords>lambdaQuery()
            .eq(FarmRecords::getPlantDetailId, detailId)
            .in(FarmRecords::getFarmType, SOWING, PLANTING, TRANSPLANTING));
    }
}
