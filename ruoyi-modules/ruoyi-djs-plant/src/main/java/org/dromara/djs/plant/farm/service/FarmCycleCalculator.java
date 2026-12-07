package org.dromara.djs.plant.farm.service;

import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.plan.domain.PlantDetails;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/** 单一地块的种植明细和农事记录划分成茬。 */
public final class FarmCycleCalculator {

    private static final Comparator<FarmRecords> RECORD_ORDER = Comparator.comparing(FarmRecords::getFarmDate)
        .thenComparing(FarmRecords::getId);
    private static final String ROTATION = "rotation";
    private static final ZoneId FARM_TIME_ZONE = ZoneId.of("Asia/Shanghai");

    private FarmCycleCalculator() {
    }

    public record Cycle(PlantDetails detail, LocalDate occupiedOn, LocalDate nextOccupiedOn,
                        LocalDate startDate, LocalDate endDate, List<FarmRecords> records) {
        public Long id() {
            return detail.getId();
        }
    }

    public static List<Cycle> calculate(List<PlantDetails> details, List<FarmRecords> records) {
        List<FarmRecords> ordered = records.stream()
            .filter(row -> row.getFarmDate() != null && !"1".equals(row.getDelFlag()))
            .sorted(RECORD_ORDER).toList();
        Map<Long, LocalDate> ownPlantingDates = new HashMap<>();
        for (FarmRecords row : ordered) {
            if (FarmLifecycleRecordService.PLANTING.equals(row.getFarmType()) && row.getPlantDetailId() != null) {
                ownPlantingDates.putIfAbsent(row.getPlantDetailId(), row.getFarmDate());
            }
        }

        List<CycleBuilder> cycles = details.stream()
            .filter(detail -> detail.getBeginActualdate() != null && !"1".equals(detail.getDelFlag()))
            .map(detail -> new CycleBuilder(detail, Integer.valueOf(1).equals(detail.getTransplantAdjusted())
                ? ownPlantingDates.getOrDefault(detail.getId(), detail.getBeginActualdate())
                : detail.getBeginActualdate()))
            .sorted(Comparator.comparing((CycleBuilder cycle) -> cycle.occupiedOn)
                .thenComparing(cycle -> cycle.detail.getId()))
            .toList();
        Map<Long, CycleBuilder> byId = new HashMap<>();
        cycles.forEach(cycle -> byId.put(cycle.detail.getId(), cycle));
        bindRotations(ordered, cycles, byId);

        for (FarmRecords row : ordered) {
            if (ROTATION.equals(row.getFarmType())) {
                continue;
            }
            CycleBuilder owner = byId.get(row.getPlantDetailId());
            if (owner == null) {
                owner = windowOwner(cycles, row);
            }
            if (owner != null) {
                owner.records.add(row);
            }
        }

        List<Cycle> result = new ArrayList<>(cycles.size());
        for (int i = 0; i < cycles.size(); i++) {
            CycleBuilder cycle = cycles.get(i);
            FarmRecords previousClose = i == 0 ? null : cycles.get(i - 1).close;
            LocalDate startDate = cycle.records.stream()
                .filter(row -> previousClose == null || !FarmLifecycleRecordService.SOWING.equals(row.getFarmType())
                    || RECORD_ORDER.compare(row, previousClose) >= 0)
                .min(RECORD_ORDER).map(FarmRecords::getFarmDate).orElse(cycle.occupiedOn);
            cycle.records.sort(RECORD_ORDER.reversed());
            result.add(new Cycle(cycle.detail, cycle.occupiedOn,
                i + 1 < cycles.size() ? cycles.get(i + 1).occupiedOn : null, startDate,
                cycle.close == null ? null : cycle.close.getFarmDate(), List.copyOf(cycle.records)));
        }
        return result;
    }

    private static void bindRotations(List<FarmRecords> ordered, List<CycleBuilder> cycles,
                                      Map<Long, CycleBuilder> byId) {
        List<FarmRecords> rotations = ordered.stream().filter(row -> ROTATION.equals(row.getFarmType())).toList();
        // 明确关联优先，老退茬只填还没关闭的茬。
        for (FarmRecords row : rotations) {
            CycleBuilder cycle = byId.get(row.getPlantDetailId());
            if (cycle != null && cycle.close == null) {
                cycle.closeWith(row);
            }
        }
        List<FarmRecords> unmatched = new ArrayList<>(
            rotations.stream().filter(row -> row.getPlantDetailId() == null).toList());

        // 先为全部老退茬单匹配时间戳，再让缺少精确证据的记录使用日期兜底。
        unmatched.removeIf(row -> bindClosestRotation(row, cycles));
        unmatched.removeIf(row -> bindLegacyRotation(row, eligibleCycles(cycles, row)
            .filter(cycle -> cycle.detail.getRotatedAt() != null).findFirst()));
        unmatched.removeIf(row -> bindLegacyRotation(row, eligibleCycles(cycles.reversed(), row)
            .filter(cycle -> cycle.detail.getRotatedAt() == null).findFirst()));
        // 同一天种下又退掉的茬：当天没有别的茬被退，这张单才归它，否则是重复单。
        for (FarmRecords row : unmatched) {
            if (cycles.stream().noneMatch(cycle -> cycle.close != null
                && row.getFarmDate().equals(cycle.close.getFarmDate()))) {
                bindLegacyRotation(row, cycles.stream().filter(cycle -> cycle.close == null
                    && cycle.detail.getRotatedAt() != null && cycle.occupiedOn.equals(row.getFarmDate())
                    && cycle.acceptsCrop(row) && !submittedBeforeHarvestEnd(cycle, row)).findFirst());
            }
        }
    }

    /** 采完才能退茬：提交日早于采完日的单不是这一茬的。 */
    private static boolean submittedBeforeHarvestEnd(CycleBuilder cycle, FarmRecords row) {
        LocalDate harvestEnd = cycle.detail.getEndHarvestdate();
        return harvestEnd != null && row.getCreateTime() != null
            && row.getCreateTime().toInstant().atZone(FARM_TIME_ZONE).toLocalDate().isBefore(harvestEnd);
    }

    private static boolean bindClosestRotation(FarmRecords row, List<CycleBuilder> cycles) {
        if (row.getCreateTime() == null) {
            return false;
        }
        return bindLegacyRotation(row, eligibleCycles(cycles, row)
            .filter(cycle -> cycle.detail.getRotatedAt() != null)
            .min(Comparator.comparingLong(cycle -> rotationTimeGap(cycle, row)))
            .filter(cycle -> rotationTimeGap(cycle, row) <= 60_000));
    }

    private static long rotationTimeGap(CycleBuilder cycle, FarmRecords row) {
        long rotatedAt = cycle.detail.getRotatedAt().atZone(FARM_TIME_ZONE).toInstant().toEpochMilli();
        return Math.abs(rotatedAt - row.getCreateTime().getTime());
    }

    private static Stream<CycleBuilder> eligibleCycles(List<CycleBuilder> cycles, FarmRecords row) {
        return cycles.stream().filter(cycle -> cycle.close == null
            && Objects.equals(cycle.detail.getPlotId(), row.getPlotId())
            // 当天才种下的先不考虑，那张单通常属于上一茬
            && cycle.occupiedOn.isBefore(row.getFarmDate()) && cycle.acceptsCrop(row));
    }

    private static boolean bindLegacyRotation(FarmRecords row, Optional<CycleBuilder> match) {
        match.ifPresent(cycle -> cycle.closeWith(row));
        return match.isPresent();
    }

    private static CycleBuilder windowOwner(List<CycleBuilder> cycles, FarmRecords row) {
        for (int i = 0; i < cycles.size(); i++) {
            CycleBuilder cycle = cycles.get(i);
            if (i > 0) {
                FarmRecords previousClose = cycles.get(i - 1).close;
                if (previousClose != null ? RECORD_ORDER.compare(row, previousClose) <= 0
                    : row.getFarmDate().isBefore(cycle.occupiedOn)) {
                    continue;
                }
            }
            if (cycle.close != null ? RECORD_ORDER.compare(row, cycle.close) > 0
                : i + 1 < cycles.size() && !row.getFarmDate().isBefore(cycles.get(i + 1).occupiedOn)) {
                continue;
            }
            if (cycle.acceptsCrop(row)) {
                return cycle;
            }
            // 补录种植日期可能早于上一茬退茬，按作物回找农事发生时已占地的最近一茬。
            for (CycleBuilder candidate : cycles.reversed()) {
                if (candidate.acceptsCrop(row) && !candidate.occupiedOn.isAfter(row.getFarmDate())
                    && (candidate.close == null || RECORD_ORDER.compare(row, candidate.close) <= 0)) {
                    return candidate;
                }
            }
            return null;
        }
        return null;
    }

    private static final class CycleBuilder {
        private final PlantDetails detail;
        private final LocalDate occupiedOn;
        private final List<FarmRecords> records = new ArrayList<>();
        private FarmRecords close;

        private CycleBuilder(PlantDetails detail, LocalDate occupiedOn) {
            this.detail = detail;
            this.occupiedOn = occupiedOn;
        }

        private boolean acceptsCrop(FarmRecords row) {
            return row.getCropId() == null || Objects.equals(row.getCropId(), detail.getCropId());
        }

        private void closeWith(FarmRecords row) {
            close = row;
            records.add(row);
        }
    }
}
