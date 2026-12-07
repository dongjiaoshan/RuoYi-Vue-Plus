package org.dromara.djs.warehouse.stat.export;

import org.dromara.djs.warehouse.stat.domain.vo.WarehouseIndicatorRecordVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class WarehouseDailyRatesTest {

    @Test
    void specRateUsesStandardPortionsAndPackLossMatchesMonthlyFormula() {
        WarehouseIndicatorRecordVo day = new WarehouseIndicatorRecordVo();
        day.setVegSpecQualifiedCount(7);
        day.setVegStandardPortionCount(140);
        day.setProdPickWeight(new BigDecimal("120"));
        day.setVegProdReturnWeight(new BigDecimal("20"));
        day.setVegPackUsageWeight(new BigDecimal("75"));
        Map<String, Object> values = new HashMap<>();

        WarehouseIndicatorExportProvider.putDailyRates(values, day);

        assertThat((BigDecimal) values.get("x.day.vegSpecQualifiedRate")).isEqualByComparingTo("5.00");
        assertThat((BigDecimal) values.get("x.day.netPickupWeight")).isEqualByComparingTo("100");
        assertThat((BigDecimal) values.get("x.day.packLossWeight")).isEqualByComparingTo("25");
        assertThat((BigDecimal) values.get("x.day.vegPackLossRate")).isEqualByComparingTo("25.00");
    }

    @Test
    void daysWithoutPackingStayBlank() {
        WarehouseIndicatorRecordVo day = new WarehouseIndicatorRecordVo();
        day.setVegStandardPortionCount(0);
        day.setVegSpecQualifiedCount(0);
        Map<String, Object> values = new HashMap<>();

        WarehouseIndicatorExportProvider.putDailyRates(values, day);

        assertThat(values.get("x.day.vegSpecQualifiedRate")).isNull();
        assertThat(values.get("x.day.vegPackLossRate")).isNull();
    }
}
