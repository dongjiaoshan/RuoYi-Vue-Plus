package org.dromara.djs.store.stat.export;

import org.dromara.djs.store.stat.mapper.StoreExportMapper.ProductDemand;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 门店需求满足率（D-0245）：先算每个需求产品当天的满足率（实发 ÷ 需求，超发按 100%），
 * 门店日值 = 各产品满足率之和 ÷ 需求产品数，月值 = 各日满足率之和 ÷ 有需求的天数。
 */
final class StoreDemandFulfillment {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private StoreDemandFulfillment() {
    }

    /** 期内没有需求时返回 null。一天的期间，结果就是日值。 */
    static BigDecimal rate(Collection<ProductDemand> demands) {
        Map<LocalDate, List<ProductDemand>> byDay = demands.stream()
            .collect(Collectors.groupingBy(ProductDemand::day, TreeMap::new, Collectors.toList()));
        return average(byDay.values().stream()
            .map(day -> average(day.stream().map(StoreDemandFulfillment::productRate).toList(), 2)).toList(), 2);
    }

    private static BigDecimal productRate(ProductDemand demand) {
        return demand.shipped().min(demand.requested()).multiply(HUNDRED)
            .divide(demand.requested(), 6, RoundingMode.HALF_UP);
    }

    private static BigDecimal average(List<BigDecimal> rates, int scale) {
        return rates.isEmpty() ? null : rates.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
            .divide(BigDecimal.valueOf(rates.size()), scale, RoundingMode.HALF_UP);
    }
}
