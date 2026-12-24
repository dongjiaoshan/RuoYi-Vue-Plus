package org.dromara.djs.warehouse.inout.domain.vo;

import java.math.BigDecimal;

/** V7-R136：原材料在当日所有有效门店需求中的剩余重量。 */
public record CutMaterialDemandWeightVo(Long materialProductId, BigDecimal remainingWeight, boolean hasNonDirectDemand) {
}
