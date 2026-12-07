package org.dromara.djs.store.stat.export;

import org.dromara.djs.store.stat.mapper.StoreExportMapper.StoreDayDemand;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class StoreDemandFulfillmentTest {

    private static StoreDayDemand day(int dayOfMonth, String requested, String fulfilled) {
        return new StoreDayDemand(LocalDate.of(2026, 11, dayOfMonth), 1L, new BigDecimal(requested), new BigDecimal(fulfilled));
    }

    @Test
    void monthlyRateIsTheAverageOfDailyRatesOnDaysWithDemand() {
        // 日值：10/10 = 100.00，2/3 = 66.67；需求为 0 的一天不参与平均。
        assertThat(StoreDemandFulfillment.averageRate(List.of(day(1, "10", "10"), day(2, "3", "2"), day(3, "0", "0"))))
            .isEqualByComparingTo("83.34");
    }

    @Test
    void dailyRateRoundsToTwoDecimals() {
        assertThat(StoreDemandFulfillment.dailyRate(day(2, "3", "2"))).isEqualByComparingTo("66.67");
    }

    @Test
    void noDemandInPeriodGivesBlank() {
        assertThat(StoreDemandFulfillment.averageRate(List.of())).isNull();
        assertThat(StoreDemandFulfillment.averageRate(List.of(day(3, "0", "0")))).isNull();
    }
}
