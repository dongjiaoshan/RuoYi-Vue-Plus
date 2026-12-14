package org.dromara.djs.warehouse.pigtrace.domain.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class PigTraceFlowVo {
    private String flowId;
    private LocalDateTime flowTime;
    private String productName;
    private String inoutType;
    private BigDecimal quantity;
    private String unit;
    private String locationName;
    private String outDest;
    private String outDestLabel;
    private String storeName;
}
