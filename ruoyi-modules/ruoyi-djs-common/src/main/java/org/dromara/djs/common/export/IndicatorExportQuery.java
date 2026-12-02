package org.dromara.djs.common.export;

import java.time.LocalDate;
import java.util.List;

/**
 * 一次导出的条件。from/to 为闭区间；按月、按年导出时取覆盖区间的整月、整年。
 *
 * @param storeIds 门店筛选，空表示全部门店（只对门店板块生效）
 */
public record IndicatorExportQuery(ExportGranularity granularity, LocalDate from, LocalDate to, List<Long> storeIds) {
}
