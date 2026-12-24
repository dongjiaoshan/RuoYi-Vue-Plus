package org.dromara.djs.warehouse.inout.domain.bo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record PickActivitySaleBo(
    @NotNull(message = "请选择作物") Long cropId,
    @NotNull @DecimalMin("0.001") @Digits(integer = 9, fraction = 3) BigDecimal weight,
    BigDecimal grossWeight,
    BigDecimal tareWeight
) {
}
