package org.dromara.djs.warehouse.pigtrace.domain.vo;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class PigTraceStockVo {
    private String stockId;
    private String productName;
    private BigDecimal stockQuantity;
    private String unit;
    private String earNo;
    private String locationName;
}
