package org.dromara.djs.warehouse.pigtrace.domain.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class PigTraceVo {
    private String marketingId;
    private LocalDate marketingDate;
    private String earNo;
    private BigDecimal marketingWeight;
    private Integer saleAgeDays;
    private BigDecimal dailyGain;
    private LocalDate receiveDate;
    private BigDecimal receiveWeight;
    private boolean processed;
    private boolean archiveAmbiguous;
}
