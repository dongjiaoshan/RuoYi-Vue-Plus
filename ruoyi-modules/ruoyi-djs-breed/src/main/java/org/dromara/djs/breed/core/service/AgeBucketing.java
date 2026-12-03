package org.dromara.djs.breed.core.service;

/**
 * 日龄 / 周龄分档：标签与上界一体，小程序库存分布和生产指标导出共用，保证两处分段完全一致。
 *
 * @param labels 分段中文标签，按顺序；最后一段为「X 以上」兜底
 * @param upper  第 i 段上界（天数，含），长度 = labels.length − 1
 */
public record AgeBucketing(String[] labels, long[] upper) {

    /** 日龄落在哪一段；超过所有上界的落最后一段。 */
    public int indexOf(long days) {
        for (int i = 0; i < upper.length; i++) {
            if (days <= upper[i]) {
                return i;
            }
        }
        return labels.length - 1;
    }

    public String labelOf(long days) {
        return labels[indexOf(days)];
    }
}
