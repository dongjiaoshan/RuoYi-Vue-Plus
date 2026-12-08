package org.dromara.djs.store.stat.export;

import org.dromara.djs.store.stat.mapper.StoreExportMapper.ProductDemand;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class StoreDemandFulfillmentTest {

    private static ProductDemand demand(int dayOfMonth, long product, String requested, String shipped) {
        return new ProductDemand(LocalDate.of(2026, 11, dayOfMonth), 1L, product, new BigDecimal(requested), new BigDecimal(shipped));
    }

    @Test
    void dailyRateAveragesProductsInsteadOfPortions() {
        // 100 份全发、1 份没发：按份合计是 99.01%，按产品平均是 50%。
        assertThat(StoreDemandFulfillment.rate(List.of(demand(1, 1, "100", "100"), demand(1, 2, "1", "0"))))
            .isEqualByComparingTo("50");
    }

    @Test
    void overShipmentDoesNotOffsetOtherProducts() {
        assertThat(StoreDemandFulfillment.rate(List.of(demand(1, 1, "2", "5"), demand(1, 2, "3", "2"))))
            .isEqualByComparingTo("83.33");
    }

    @Test
    void monthlyRateAveragesDaysWithDemand() {
        // 1 日 (100 + 100) ÷ 2 = 100；2 日 0；月 = 50，不是三个产品平均的 66.67。
        assertThat(StoreDemandFulfillment.rate(List.of(demand(1, 1, "2", "2"), demand(1, 2, "3", "3"), demand(2, 1, "1", "0"))))
            .isEqualByComparingTo("50");
    }

    @Test
    void noDemandInPeriodGivesBlank() {
        assertThat(StoreDemandFulfillment.rate(List.of())).isNull();
    }
}
