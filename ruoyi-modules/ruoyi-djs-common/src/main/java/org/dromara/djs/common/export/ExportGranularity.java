package org.dromara.djs.common.export;

/** 导出粒度：每行一天、一月或一年。 */
public enum ExportGranularity {
    DAY("日", "日期"),
    MONTH("月", "月份"),
    YEAR("年", "年份");

    private final String label;
    private final String periodHeader;

    ExportGranularity(String label, String periodHeader) {
        this.label = label;
        this.periodHeader = periodHeader;
    }

    public String label() {
        return label;
    }

    public String periodHeader() {
        return periodHeader;
    }
}
