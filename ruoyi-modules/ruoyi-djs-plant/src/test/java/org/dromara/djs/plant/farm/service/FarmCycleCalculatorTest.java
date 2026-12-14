package org.dromara.djs.plant.farm.service;

import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.service.FarmCycleCalculator.Cycle;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("local")
@Tag("dev")
class FarmCycleCalculatorTest {

    @Test
    void closedWindowsSplitSameDayByIdAndKeepEarlyExplicitSowing() {
        var first = detail(1, 10, 2);
        var second = detail(2, 10, 12);
        var rows = List.of(
            record(10, "tillage_break", 1, null, null),
            record(30, "sowing", 8, 10L, 2L),
            record(40, "weed", 10, 10L, null),
            record(41, "rotation", 10, 10L, 1L),
            record(42, "tillage_prepare", 10, null, null),
            record(43, "rotation", 10, 10L, 1L),
            record(44, "disaster", 11, 10L, 999L),
            record(45, "harvest_activity", 15, 10L, null),
            record(46, "irrigation", 16, 20L, null),
            record(47, "rotation", 18, 10L, null),
            record(48, "rotation", 19, 10L, null));

        List<Cycle> cycles = FarmCycleCalculator.calculate(List.of(second, first), rows);

        assertThat(cycles).extracting(Cycle::id).containsExactly(1L, 2L);
        assertThat(cycles.getFirst().startDate()).isEqualTo(day(1));
        assertThat(cycles.getFirst().endDate()).isEqualTo(day(10));
        assertThat(cycles.getFirst().records()).extracting(FarmRecords::getId).containsExactly(41L, 40L, 10L);
        assertThat(cycles.getLast().startDate()).isEqualTo(day(10));
        assertThat(cycles.getLast().endDate()).isEqualTo(day(18));
        assertThat(cycles.getLast().records()).extracting(FarmRecords::getId)
            .containsExactly(47L, 45L, 44L, 42L, 30L);
    }

    @Test
    void mismatchedWindowUsesMostRecentOccupiedMatchingCycleThatHasNotClosed() {
        var previous = detail(1, 10, 2);
        var olderMatch = detail(2, 20, 16);
        var next = detail(3, 20, 18);
        var futureMatch = detail(4, 20, 21);
        var rows = List.of(record(39, "irrigation", 15, 20L, null), record(40, "irrigation", 18, 20L, null),
            record(41, "rotation", 18, 20L, 2L), record(42, "irrigation", 19, 20L, null),
            record(43, "rotation", 20, 10L, 1L), record(44, "rotation", 20, 20L, 3L));

        var cycles = FarmCycleCalculator.calculate(List.of(previous, olderMatch, next, futureMatch), rows);

        assertThat(cycles.get(0).records()).extracting(FarmRecords::getId).containsExactly(43L);
        assertThat(cycles.get(1).records()).extracting(FarmRecords::getId).containsExactly(41L);
        assertThat(cycles.get(2).records()).extracting(FarmRecords::getId).containsExactly(44L, 42L, 40L);
        assertThat(cycles.get(3).records()).isEmpty();
    }

    @Test
    void startDateKeepsOwnPlantingBeforePreviousCloseButExcludesEarlierSowing() {
        var previous = detail(1, 10, 2);
        var next = detail(2, 20, 18);
        var rows = List.of(record(40, "sowing", 15, 20L, 2L), record(41, "planting", 18, 20L, 2L),
            record(42, "rotation", 20, 10L, 1L), record(43, "irrigation", 21, 20L, 2L));

        var cycle = FarmCycleCalculator.calculate(List.of(previous, next), rows).getLast();

        assertThat(cycle.startDate()).isEqualTo(day(18));
        assertThat(cycle.records()).extracting(FarmRecords::getId).containsExactly(43L, 41L, 40L);
    }

    @Test
    void oldRotationChoosesMostRecentlyOccupiedMatchingOpenCycle() {
        var first = detail(1, 10, 3);
        var middle = detail(2, 20, 7);
        var last = detail(3, 10, 9);
        var rows = List.of(record(13, "rotation", 12, 10L, null),
            record(15, "rotation", 15, null, null), record(11, "rotation", 1, null, null),
            record(16, "rotation", 16, 10L, 99L), record(14, "rotation", 13, 10L, null));
        var cycles = FarmCycleCalculator.calculate(List.of(first, middle, last), rows);

        assertThat(cycles).extracting(Cycle::endDate).containsExactly(day(13), day(15), day(12));
        assertThat(cycles.getFirst().records()).extracting(FarmRecords::getId).containsExactly(14L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void legacyRotationKeepsSameDayReplantOpenAndPreservesLaterWork(boolean hasRotatedAt) {
        var first = detail(1, 10, 1);
        var second = detail(2, 10, 10);
        var rotation = record(41, "rotation", 10, 10L, null);
        rotation.setCreateTime(createdOn(10));
        if (hasRotatedAt) {
            first.setRotatedAt(day(10).atTime(9, 0).plusSeconds(60));
        }

        var cycles = FarmCycleCalculator.calculate(List.of(second, first), List.of(
            record(40, "weed", 10, 10L, null), rotation,
            record(42, "tillage_prepare", 10, null, null),
            record(43, "rotation", 10, 10L, null),
            record(44, "irrigation", 12, 10L, null)));

        assertThat(cycles).extracting(Cycle::endDate).containsExactly(day(10), null);
        assertThat(cycles.getFirst().records()).extracting(FarmRecords::getId).containsExactly(41L, 40L);
        assertThat(cycles.getLast().records()).extracting(FarmRecords::getId).containsExactly(44L, 42L);
    }

    @Test
    void exactMatchesAcrossAllLegacyRotationsTakePriorityOverAnEarlierUndatedRecord() {
        var first = detail(1, 10, 1);
        first.setRotatedAt(day(10).atTime(9, 0).plusSeconds(60));
        var second = detail(2, 10, 9);
        second.setRotatedAt(day(10).atTime(9, 0).plusSeconds(5));
        var third = detail(3, 10, 10);
        var fallback = record(40, "rotation", 9, 10L, null);
        var exact = record(41, "rotation", 10, 10L, null);
        exact.setCreateTime(createdOn(10));
        var later = record(42, "rotation", 15, 10L, null);

        var cycles = FarmCycleCalculator.calculate(List.of(third, second, first), List.of(later, exact, fallback));

        assertThat(cycles).extracting(Cycle::endDate).containsExactly(day(9), day(10), day(15));
        assertThat(cycles.get(0).records()).containsExactly(fallback);
        assertThat(cycles.get(1).records()).containsExactly(exact);
        assertThat(cycles.get(2).records()).containsExactly(later);
    }

    @Test
    void legacyRotationWithNoCloseTimestampMatchUsesOldestMarkedCycle() {
        var first = detail(1, 10, 1);
        first.setRotatedAt(day(10).atTime(9, 0).plusSeconds(61));
        var second = detail(2, 10, 4);
        second.setRotatedAt(day(10).atTime(9, 0).plusSeconds(62));
        var third = detail(3, 10, 6);
        var fallback = record(40, "rotation", 10, 10L, null);
        fallback.setCreateTime(createdOn(10));
        var undated = record(41, "rotation", 11, 10L, null);

        var cycles = FarmCycleCalculator.calculate(List.of(third, second, first), List.of(undated, fallback));

        assertThat(cycles).extracting(Cycle::endDate).containsExactly(day(10), day(11), null);
        assertThat(cycles.get(0).records()).containsExactly(fallback);
        assertThat(cycles.get(1).records()).containsExactly(undated);
    }

    @Test
    void duplicateLegacyRotationNeverClosesCyclePlantedThatDay() {
        var first = detail(1, 10, 1);
        first.setRotatedAt(day(10).atTime(9, 0));
        var second = detail(2, 10, 10);
        second.setRotatedAt(day(10).atTime(9, 0).plusSeconds(30));
        var rotation = record(40, "rotation", 10, 10L, null);
        rotation.setCreateTime(createdOn(10));
        var duplicate = record(41, "rotation", 10, 10L, null);
        duplicate.setCreateTime(new Date(createdOn(10).getTime() + 30_000));
        var secondRotation = record(44, "rotation", 20, 10L, null);
        secondRotation.setCreateTime(createdOn(20));

        var cycles = FarmCycleCalculator.calculate(List.of(first, second), List.of(rotation, duplicate,
            record(42, "tillage_break", 10, null, null), record(43, "weed", 15, 10L, null), secondRotation));

        assertThat(cycles).extracting(Cycle::endDate).containsExactly(day(10), day(20));
        assertThat(cycles.getLast().records()).extracting(FarmRecords::getId).containsExactly(44L, 43L, 42L);
    }

    @Test
    void unmarkedFirstCycleKeepsItsRotationWhenSecondIsPlantedThatDay() {
        var first = detail(1, 10, 1);
        var second = detail(2, 10, 10);
        second.setRotatedAt(day(20).atTime(9, 0));
        var firstRotation = record(40, "rotation", 10, 10L, null);
        firstRotation.setCreateTime(createdOn(10));
        var secondRotation = record(42, "rotation", 20, 10L, null);

        var cycles = FarmCycleCalculator.calculate(List.of(first, second),
            List.of(firstRotation, record(41, "weed", 15, 10L, null), secondRotation));

        assertThat(cycles).extracting(Cycle::endDate).containsExactly(day(10), day(20));
        assertThat(cycles.getLast().records()).extracting(FarmRecords::getId).containsExactly(42L, 41L);
    }

    @Test
    void legacyRotationClosesCyclePlantedAndRotatedTheSameDay() {
        var first = detail(1, 10, 1);
        first.setRotatedAt(day(5).atTime(9, 0));
        var sameDay = detail(2, 10, 10);
        sameDay.setRotatedAt(day(10).atTime(9, 0));
        var last = detail(3, 10, 12);
        var firstRotation = record(40, "rotation", 5, 10L, null);
        firstRotation.setCreateTime(createdOn(5));
        var sameDayRotation = record(41, "rotation", 10, 10L, null);
        sameDayRotation.setCreateTime(createdOn(10));

        var cycles = FarmCycleCalculator.calculate(List.of(first, sameDay, last), List.of(firstRotation,
            sameDayRotation, record(42, "tillage_break", 11, null, null), record(43, "weed", 13, 10L, null)));

        assertThat(cycles).extracting(Cycle::endDate).containsExactly(day(5), day(10), null);
        assertThat(cycles.getLast().startDate()).isEqualTo(day(11));
        assertThat(cycles.getLast().records()).extracting(FarmRecords::getId).containsExactly(43L, 42L);
    }

    @Test
    void duplicateLegacyRotationKeepsHarvestedButUnrotatedReplantOpen() {
        var first = detail(1, 10, 1);
        first.setRotatedAt(day(10).atTime(9, 0));
        var second = detail(2, 10, 10);
        second.setRotatedAt(day(10).atTime(9, 0).plusSeconds(30));
        var rotation = record(40, "rotation", 10, 10L, null);
        rotation.setCreateTime(createdOn(10));
        var duplicate = record(41, "rotation", 10, 10L, null);
        duplicate.setCreateTime(new Date(createdOn(10).getTime() + 30_000));

        var cycles = FarmCycleCalculator.calculate(List.of(first, second),
            List.of(rotation, duplicate, record(42, "weed", 15, 10L, null)));

        assertThat(cycles).extracting(Cycle::endDate).containsExactly(day(10), null);
        assertThat(cycles.getLast().records()).extracting(FarmRecords::getId).containsExactly(42L);
    }

    @Test
    void legacyRotationSubmittedBeforeHarvestEndedNeverClosesSameDayCycle() {
        var first = detail(1, 10, 1);
        first.setRotatedAt(day(10).atTime(9, 0));
        var second = detail(2, 10, 11);
        second.setEndHarvestdate(day(20));
        second.setRotatedAt(day(10).atTime(9, 0).plusSeconds(30));
        var rotation = record(40, "rotation", 10, 10L, null);
        rotation.setCreateTime(createdOn(10));
        var duplicate = record(41, "rotation", 11, 10L, null);
        duplicate.setCreateTime(new Date(createdOn(10).getTime() + 30_000));

        var cycles = FarmCycleCalculator.calculate(List.of(first, second), List.of(rotation, duplicate,
            record(42, "tillage_break", 11, null, null), record(43, "weed", 15, 10L, null)));

        assertThat(cycles).extracting(Cycle::endDate).containsExactly(day(10), null);
        assertThat(cycles.getLast().records()).extracting(FarmRecords::getId).containsExactly(43L, 42L);
    }

    private Date createdOn(int date) {
        return Date.from(day(date).atTime(9, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant());
    }

    @Test
    void openPreviousCycleSplitsAtNextOccupancyAndEmptyCycleFallsBackToOccupancy() {
        var first = detail(1, 10, 3);
        var next = detail(2, 10, 10);
        var empty = detail(3, 10, 20);
        var deleted = detail(4, 10, 12);
        deleted.setDelFlag("1");
        var pending = detail(5, 10, 30);
        pending.setBeginActualdate(null);
        FarmRecords removed = record(16, "weed", 21, 10L, null);
        removed.setDelFlag("1");

        var cycles = FarmCycleCalculator.calculate(List.of(empty, first, deleted, next, pending),
            List.of(record(14, "fertilize", 9, 10L, null), record(15, "planting", 10, 10L, null), removed));

        assertThat(cycles).extracting(Cycle::startDate).containsExactly(day(9), day(10), day(20));
        assertThat(cycles).extracting(Cycle::endDate).containsOnlyNulls();
        assertThat(cycles.getFirst().nextOccupiedOn()).isEqualTo(day(10));
        assertThat(cycles.getLast().records()).isEmpty();
        assertThat(cycles.getLast().nextOccupiedOn()).isNull();
    }

    @Test
    void transplantOccupancyUsesOwnPlantingAndBreaksTiesByDetailId() {
        var transplanted = detail(4, 10, 2);
        transplanted.setTransplantAdjusted(1);
        var missingPlanting = detail(2, 10, 5);
        missingPlanting.setTransplantAdjusted(1);
        var ordinary = detail(3, 20, 5);
        var rows = List.of(record(90, "transplanting", 15, 10L, 4L),
            record(91, "planting", 3, 10L, 99L),
            record(92, "sowing", 2, 10L, 2L));

        var cycles = FarmCycleCalculator.calculate(List.of(transplanted, ordinary, missingPlanting), rows);

        assertThat(cycles).extracting(Cycle::id).containsExactly(2L, 3L, 4L);
        assertThat(cycles).extracting(Cycle::occupiedOn).containsExactly(day(5), day(5), day(15));
        assertThat(cycles.getFirst().startDate()).isEqualTo(day(2));
        assertThat(cycles.getLast().startDate()).isEqualTo(day(15));
    }

    private PlantDetails detail(long id, long crop, int occupied) {
        var detail = new PlantDetails();
        detail.setId(id);
        detail.setCropId(crop);
        detail.setBeginActualdate(day(occupied));
        return detail;
    }

    private FarmRecords record(long id, String type, int date, Long crop, Long detail) {
        var row = new FarmRecords();
        row.setId(id);
        row.setFarmType(type);
        row.setFarmDate(day(date));
        row.setCropId(crop);
        row.setPlantDetailId(detail);
        return row;
    }

    private LocalDate day(int day) {
        return LocalDate.of(2026, 6, day);
    }
}
