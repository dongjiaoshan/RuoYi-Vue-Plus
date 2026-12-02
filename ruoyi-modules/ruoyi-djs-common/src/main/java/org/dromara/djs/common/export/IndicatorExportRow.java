package org.dromara.djs.common.export;

import java.util.Map;

/**
 * 导出数据表的一行：一个期间（门店板块再分门店）。values 以注册表里的字段名取值。
 *
 * @param period 期间标签，如 2026-11-25、2026-11、2026
 * @param store  门店名，非门店板块为 null
 */
public record IndicatorExportRow(String period, String store, Map<String, Object> values) {
}
