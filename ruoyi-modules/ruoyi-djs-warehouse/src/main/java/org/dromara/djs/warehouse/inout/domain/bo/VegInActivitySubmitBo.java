package org.dromara.djs.warehouse.inout.domain.bo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.List;

public record VegInActivitySubmitBo(
    @NotNull(message = "请选择活动地块") Long plantDetailId,
    Long productId,
    @NotNull @DecimalMin("0.001") @Digits(integer = 9, fraction = 3) BigDecimal weight,
    BigDecimal grossWeight,
    BigDecimal tareWeight,
    @NotEmpty(message = "请选择采摘班组") List<Long> teamIds,
    Integer perfPercent
) {
}
