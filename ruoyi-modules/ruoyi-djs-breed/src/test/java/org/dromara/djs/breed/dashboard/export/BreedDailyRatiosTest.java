package org.dromara.djs.breed.dashboard.export;

import org.dromara.djs.breed.dashboard.domain.vo.FarmIndicatorRecordVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class BreedDailyRatiosTest {

    @Test
    void dividesTheDaysOwnBasesAndLeavesDaysWithoutBusinessBlank() {
        FarmIndicatorRecordVo day = new FarmIndicatorRecordVo();
        day.setNewProductionSowCount(2);
        day.setBreedingSowCount(4);
        day.setRepeatBreedingSowCount(1);
        day.setFarrowSowCount(3);
        day.setFarrowParitySum(4);
        day.setFarrowParityValidCount(3);
        day.setHealthyBornCount(30);
        day.setSmallLiveBornLitterCount(1);
        day.setGestationDaysSum(345);
        day.setGestationValidCount(3);
        day.setMateLitterCount(0);
        day.setCohortFarrowCount(0);
        day.setNpdDays(9);
        day.setEndProductionSowCount(180);
        day.setWeanTotalWeight(new BigDecimal("50"));
        day.setWeanedPigletCount(10);
        day.setWeanBreedDaysSum(0);
        day.setWeanBreedValidCount(0);
        Map<String, Object> values = new HashMap<>();

        BreedDailyRatios.put(values, day);

        assertThat(values.get("x.day.reserveFirstBreed")).isEqualTo(2);
        assertThat((BigDecimal) values.get("x.day.repeatBreedingRate")).isEqualByComparingTo("25.00");
        assertThat((BigDecimal) values.get("x.day.avgFarrowParity")).isEqualByComparingTo("1.33");
        assertThat((BigDecimal) values.get("x.day.avgHealthyPerLitter")).isEqualByComparingTo("10.000");
        assertThat((BigDecimal) values.get("x.day.smallLitterRate")).isEqualByComparingTo("33.33");
        assertThat((BigDecimal) values.get("x.day.avgGestationDays")).isEqualByComparingTo("115.0");
        assertThat((BigDecimal) values.get("x.day.npdPerHead")).isEqualByComparingTo("0.050");
        assertThat((BigDecimal) values.get("x.day.avgWeanWeight")).isEqualByComparingTo("5.000");
        assertThat(values.get("x.day.farrowRate")).as("当天没有到预产期的批次").isNull();
        assertThat(values.get("x.day.weanBreedInterval")).as("当天没有断奶后配种").isNull();
        assertThat(values.get("x.day.avgMarketingAgeDays")).as("基数缺失").isNull();
    }

    @Test
    void missingDayAddsNothing() {
        Map<String, Object> values = new HashMap<>();
        BreedDailyRatios.put(values, null);
        assertThat(values).isEmpty();
    }
}
