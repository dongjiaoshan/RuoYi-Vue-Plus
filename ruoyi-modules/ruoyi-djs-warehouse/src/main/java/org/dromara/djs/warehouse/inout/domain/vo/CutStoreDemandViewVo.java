package org.dromara.djs.warehouse.inout.domain.vo;

import java.math.BigDecimal;
import java.util.List;

/** 同一次读取的原料需求汇总和待处理门店需求。 */
public record CutStoreDemandViewVo(boolean hasTodayDemand, BigDecimal todayRemainingDemandWeight,
                                  boolean hasNonDirectTodayDemand, List<CutStoreDemandVo> demands) {
}
