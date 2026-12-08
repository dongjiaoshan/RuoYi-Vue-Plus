package org.dromara.djs.warehouse.stat.export;

import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper.DemandLine;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class DemandMetricsTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

    private static DemandLine line(String belong, long product, String name, String spec, String unit, String qty) {
        return line(belong, product, name, spec, null, unit, qty);
    }

    private static DemandLine line(String belong, long product, String name, String spec, Long material, String unit, String qty) {
        return new DemandLine(DAY, 1L, belong, product, name, spec, material, unit, new BigDecimal(qty));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {
        "黑毛猪五花肉500g/份,NULL,0.500", "黑毛猪板油1000g/份,NULL,1.000", "猪肉,2斤装,1", "里脊,1kg/包,1",
        "黑毛猪腰柳肉250克/份,NULL,0.250"})
    void parsesUnitWeightFromNameThenSpec(String name, String spec, String kg) {
        assertThat(DemandMetrics.unitWeightKg(name, spec)).isEqualByComparingTo(kg);
    }

    @Test
    void unparsableUnitWeightIsNull() {
        assertThat(DemandMetrics.unitWeightKg("猪肚", null)).isNull();
    }

    @Test
    void aggregatesDemandByBelongType() {
        var metrics = new DemandMetrics();
        metrics.add(line("vegetable", 1, "菜心", null, "份", "3"));
        metrics.add(line("vegetable", 1, "菜心", null, "份", "2"));
        metrics.add(line("vegetable", 2, "南瓜", null, "kg", "5"));
        metrics.add(line("white_bar", 3, "半扇", null, "kg", "2"));
        metrics.add(line("white_bar", 4, "整只", null, "kg", "1"));
        metrics.add(line("pork", 5, "通排", null, "KG", "1.5"));
        metrics.add(line("pork", 6, "黑毛猪五花肉500g/份", null, "份", "4"));
        metrics.add(line("pork", 7, "猪蹄", null, "份", "2"));
        metrics.add(line("egg", 8, "土鸡蛋", null, "枚", "30"));
        metrics.add(line("other", 9, "蜂蜜", null, "公斤", "2"));
        Map<String, Object> values = new HashMap<>();
        metrics.putInto(values);

        assertThat((BigDecimal) values.get("x.vegDemandPortions")).as("kg 单不计份").isEqualByComparingTo("5");
        assertThat(values.get("x.vegDemandSkuCount")).as("品类含 kg 单，按产品去重").isEqualTo(2);
        assertThat((BigDecimal) values.get("x.whiteBarDemandSides")).as("半扇 1、整只 2").isEqualByComparingTo("4");
        assertThat((BigDecimal) values.get("x.porkDemandKg")).isEqualByComparingTo("3.5");
        assertThat((BigDecimal) values.get("x.porkDemandUnconverted")).isEqualByComparingTo("2");
        assertThat((BigDecimal) values.get("x.otherDemandPieces")).isEqualByComparingTo("30");
        assertThat((BigDecimal) values.get("x.otherDemandKg")).isEqualByComparingTo("2");
    }

    @Test
    void countsRawMaterialsAndOtherProductsOnce() {
        var metrics = new DemandMetrics();
        metrics.add(line("vegetable", 1, "有机松花菜400g", null, 100L, "份", "3"));
        metrics.add(line("vegetable", 2, "有机松花菜800g", null, 100L, "份", "1"));
        metrics.add(line("vegetable", 3, "没配原材料的菜", null, null, "份", "1"));
        metrics.add(line("egg", 8, "土鸡蛋", null, 200L, "枚", "30"));
        metrics.add(line("egg", 8, "土鸡蛋", null, 200L, "枚", "10"));
        metrics.add(line("other", 9, "蜂蜜", null, null, "公斤", "2"));
        Map<String, Object> values = new HashMap<>();
        metrics.putInto(values);

        assertThat(values).containsEntry("x.vegDemandSkuCount", 3).containsEntry("x.vegDemandMaterialCount", 2)
            .containsEntry("x.otherDemandSkuCount", 2);
    }
}
