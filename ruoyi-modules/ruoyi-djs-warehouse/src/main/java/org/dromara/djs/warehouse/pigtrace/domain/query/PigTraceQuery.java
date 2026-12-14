package org.dromara.djs.warehouse.pigtrace.domain.query;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.djs.warehouse.report.WarehouseReportQuery;

@Data
@EqualsAndHashCode(callSuper = true)
public class PigTraceQuery extends WarehouseReportQuery {
    private String earNo;
    private Boolean processed;
}
