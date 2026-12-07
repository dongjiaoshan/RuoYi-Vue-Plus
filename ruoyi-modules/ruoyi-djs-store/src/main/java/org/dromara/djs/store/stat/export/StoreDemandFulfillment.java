package org.dromara.djs.store.stat.export;

import org.dromara.djs.store.stat.mapper.StoreExportMapper.StoreDayDemand;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 门店果蔬产品需求满足率（D-0240 / D-0241）：与仓库第 22、27 行同一算法，只是按门店拆开。
 * 日值 = 当天满足份数 ÷ 需求份数 × 100（保留 2 位）；月值 = 当月有需求的各天日值的算术平均。
 */
final class StoreDemandFulfillment {

    private StoreDemandFulfillment() {
    }

    static BigDecimal dailyRate(StoreDayDemand day) {
        if (day.requested() == null || day.requested().signum() == 0) {
            return null;
        }
        return day.fulfilled().multiply(BigDecimal.valueOf(100)).divide(day.requested(), 2, RoundingMode.HALF_UP);
    }

    /** 期内有需求的天数为 0 时返回 null。 */
    static BigDecimal averageRate(List<StoreDayDemand> days) {
        List<BigDecimal> rates = days.stream().map(StoreDemandFulfillment::dailyRate)
            .filter(rate -> rate != null).toList();
        if (rates.isEmpty()) {
            return null;
        }
        return rates.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
            .divide(BigDecimal.valueOf(rates.size()), 2, RoundingMode.HALF_UP);
    }
}
