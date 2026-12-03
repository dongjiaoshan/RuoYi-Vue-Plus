package org.dromara.djs.common.export;

import java.util.List;

/**
 * 某个板块的指标导出取数。实现放在各板块模块里，复用该板块已有的日、月、年统计服务，
 * 不另算一套口径；公共模块只负责按注册表拼表。
 */
public interface IndicatorExportProvider {

    /** 板块编码，与注册表文件名一致：breed / plant / warehouse / store。 */
    String domain();

    /** 板块中文名，作数据表名前缀。 */
    String label();

    /** 板块在文件里的排列顺序。 */
    int order();

    /** 是否每家门店单独一行（门店板块）。 */
    default boolean perStore() {
        return false;
    }

    /** 随后台配置变化的列（如按「育肥日龄阶段配置」分档的日龄分布），排在注册表列之后。 */
    default List<IndicatorColumn> dynamicColumns(ExportGranularity granularity) {
        return List.of();
    }

    /** 按粒度逐期取数，期间按时间正序。 */
    List<IndicatorExportRow> rows(IndicatorExportQuery query);

    /** 该板块在本次导出范围内的数据完整度提示，写进「说明」表。 */
    default List<String> dataNotes(IndicatorExportQuery query) {
        return List.of();
    }
}
