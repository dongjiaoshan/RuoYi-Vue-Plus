package org.dromara.djs.store.returns.record.domain.query;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.djs.warehouse.report.WarehouseReportQuery;

@Data
@EqualsAndHashCode(callSuper = true)
public class ReturnRecordQuery extends WarehouseReportQuery {
    private String returnType;
    private Long storeId;
    private String returnOrgCode;
    private String productCategory;
}
