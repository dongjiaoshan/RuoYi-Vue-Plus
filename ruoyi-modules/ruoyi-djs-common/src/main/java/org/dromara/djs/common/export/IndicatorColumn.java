package org.dromara.djs.common.export;

import java.math.BigDecimal;

/**
 * 注册表中的一列指标（classpath:djs-export/&lt;板块&gt;.json）。
 *
 * @param row         核对表 Excel 行号；看板额外指标为 null
 * @param granularity DAY / MONTH / YEAR，指标只出现在对应粒度的数据表
 * @param field       取值字段
 * @param num         分子字段，比率与均值类才有；与 den 成对
 * @param den         分母字段
 * @param factor      结果 = 分子 ÷ 分母 × factor（百分比为 100）
 * @param caliber     口径说明，写进「指标说明」表
 */
public record IndicatorColumn(String name, String unit, Integer row, ExportGranularity granularity, String field,
                              String num, String den, BigDecimal factor, String caliber) {

    public String header() {
        return unit == null || unit.isBlank() ? name : name + "（" + unit + "）";
    }

    public boolean hasRatioParts() {
        return num != null && den != null;
    }
}
