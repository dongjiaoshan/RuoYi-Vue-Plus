package org.dromara.djs.warehouse.pigtrace.domain.query;

import lombok.Data;

@Data
public class PigTraceFlowQuery {
    private String inoutType;
    private Long locationId;
    private String outDest;
    private Long storeId;
}
