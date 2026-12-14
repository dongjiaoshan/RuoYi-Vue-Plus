package org.dromara.djs.warehouse.inout.domain.vo;

import java.math.BigDecimal;

public record PickActivityCropVo(Long cropId, String cropName, String thumbUrl, BigDecimal saleWeight) {
}
