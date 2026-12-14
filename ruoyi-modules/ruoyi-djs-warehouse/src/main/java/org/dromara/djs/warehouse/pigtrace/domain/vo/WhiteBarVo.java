package org.dromara.djs.warehouse.pigtrace.domain.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class WhiteBarVo {
    private String rowKey;
    private String halfName;
    private BigDecimal halfWeight;
    private LocalDate processedDate;
    private String destination;
    private String outDest;
    private String outDestLabel;
    private String storeId;
    private String storeName;
    private BigDecimal cutTotalWeight;
    private BigDecimal cutProductWeight;
    private BigDecimal cutLossWeight;
    private BigDecimal cutRate;
    private boolean cutCompleted;
    private LocalDateTime cutCompletedTime;
}
