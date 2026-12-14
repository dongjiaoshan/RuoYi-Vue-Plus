package org.dromara.djs.store.returns.record.domain.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class ReturnRecordVo {
    private String id;
    private LocalDate returnDate;
    private String returnType;
    private String storeId;
    private String storeName;
    private String returnOrgCode;
    private String returnOrgName;
    private String productCategory;
    private String productName;
    private String productSpec;
    private BigDecimal returnQuantity;
    private String returnQuantityUnit;
    private BigDecimal inboundQuantity;
    private String inboundUnit;
    private String locationId;
    private String locationName;
    private BigDecimal discardQuantity;
    private String discardUnit;
}
