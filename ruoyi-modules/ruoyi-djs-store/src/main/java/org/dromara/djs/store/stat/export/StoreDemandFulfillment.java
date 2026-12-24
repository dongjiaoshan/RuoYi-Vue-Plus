package org.dromara.djs.store.stat.export;

import org.dromara.djs.store.stat.mapper.StoreExportMapper.FulfillmentDemand;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 门店需求满足率（D-0245）：先算每个需求产品当天的满足率（实发 ÷ 需求，超发按 100%），
 * 门店日值 = 各产品满足率之和 ÷ 需求产品数，月值 = 各日满足率之和 ÷ 有需求的天数。
 */
final class StoreDemandFulfillment {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private StoreDemandFulfillment() {
    }

    /** 同日、同店、同产品且同计量维度的需求行先合计，再算单品满足率。 */
    static Collection<ProductDemand> groupDemands(List<FulfillmentDemand> demands, Map<Long, BigDecimal> arrivals) {
        Map<ProductKey, ProductDemand> products = new HashMap<>();
        for (FulfillmentDemand demand : demands) {
            ProductKey key = new ProductKey(demand.day(), demand.storeId(), demand.productId(), demand.byWeight());
            BigDecimal arrived = arrivals.getOrDefault(demand.demandId(), BigDecimal.ZERO);
            ProductDemand product = new ProductDemand(demand.day(), demand.storeId(), demand.requested(), arrived);
            products.merge(key, product, (left, right) -> new ProductDemand(
                left.day(), left.storeId(), left.requested().add(right.requested()), left.arrived().add(right.arrived())));
        }
        return products.values();
    }

    /** 期内没有需求时返回 null。一天的期间，结果就是日值。 */
    static BigDecimal rate(Collection<ProductDemand> demands) {
        if (demands.isEmpty()) {
            return null;
        }
        Map<LocalDate, List<ProductDemand>> byDay = demands.stream().collect(Collectors.groupingBy(ProductDemand::day));
        BigDecimal dailyRateSum = byDay.values().stream().map(day -> day.stream()
                .map(StoreDemandFulfillment::productRate).reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(day.size()), MathContext.DECIMAL128))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        return dailyRateSum.divide(BigDecimal.valueOf(byDay.size()), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal productRate(ProductDemand demand) {
        return demand.arrived().min(demand.requested()).multiply(HUNDRED)
            .divide(demand.requested(), MathContext.DECIMAL128);
    }

    record ProductDemand(LocalDate day, Long storeId, BigDecimal requested, BigDecimal arrived) {}

    private record ProductKey(LocalDate day, Long storeId, Long productId, boolean byWeight) {}
}
