package org.dromara.djs.breed.dashboard.export;

import org.dromara.djs.breed.dashboard.domain.vo.FarmIndicatorRecordVo;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * D-0238：月度指标的日度值，按当日基数相除（字段加 {@code x.day.} 前缀）。
 * 分母为 0 表示当天没有这类业务，留空；不跨日平均，月值以月表为准。
 */
final class BreedDailyRatios {

    private BreedDailyRatios() {
    }

    static void put(Map<String, Object> values, FarmIndicatorRecordVo day) {
        if (day == null) {
            return;
        }
        values.put("x.day.reserveFirstBreed", day.getNewProductionSowCount());
        values.put("x.day.repeatBreedingRate", ratio(day.getRepeatBreedingSowCount(), day.getBreedingSowCount(), 100, 2));
        values.put("x.day.avgEntryFirstBreedDays", ratio(day.getEntryFirstBreedDaysSum(), day.getEntryFirstBreedValidCount(), 1, 1));
        values.put("x.day.avgReserveFirstBreedAgeDays",
            ratio(day.getReserveFirstBreedAgeDaysSum(), day.getReserveFirstBreedAgeValidCount(), 1, 1));
        values.put("x.day.weanBreedInterval", ratio(day.getWeanBreedDaysSum(), day.getWeanBreedValidCount(), 1, 3));
        values.put("x.day.avgFarrowParity", ratio(day.getFarrowParitySum(), day.getFarrowParityValidCount(), 1, 2));
        values.put("x.day.smallLitterRate", ratio(day.getSmallLiveBornLitterCount(), day.getFarrowSowCount(), 100, 2));
        values.put("x.day.avgHealthyPerLitter", ratio(day.getHealthyBornCount(), day.getFarrowSowCount(), 1, 3));
        values.put("x.day.avgGestationDays", ratio(day.getGestationDaysSum(), day.getGestationValidCount(), 1, 1));
        values.put("x.day.avgMarketingAgeDays", ratio(day.getMarketingAgeDaysSum(), day.getMarketingAgeValidCount(), 1, 1));
        values.put("x.day.farrowRate", ratio(day.getCohortFarrowCount(), day.getMateLitterCount(), 100, 2));
        values.put("x.day.npdPerHead", ratio(day.getNpdDays(), day.getEndProductionSowCount(), 1, 3));
        values.put("x.day.avgWeanWeight", ratio(day.getWeanTotalWeight(), day.getWeanedPigletCount(), 1, 3));
    }

    static BigDecimal ratio(Number numerator, Number denominator, int factor, int scale) {
        if (numerator == null || denominator == null) {
            return null;
        }
        BigDecimal den = new BigDecimal(denominator.toString());
        if (den.signum() == 0) {
            return null;
        }
        return new BigDecimal(numerator.toString()).multiply(BigDecimal.valueOf(factor))
            .divide(den, scale, RoundingMode.HALF_UP);
    }
}
