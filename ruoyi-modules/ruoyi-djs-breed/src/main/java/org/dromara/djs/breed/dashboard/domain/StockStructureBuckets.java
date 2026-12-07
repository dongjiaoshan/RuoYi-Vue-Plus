package org.dromara.djs.breed.dashboard.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 养殖日末存栏结构的维度与分档（D-0235 / D-0236，分档沿用甲方看板 V1）。
 *
 * <p>每个维度都带兜底档（未知、超出范围），保证各档之和等于对应猪群的日末存栏：
 * 母猪状态 = 全部母猪；胎次 = 生产母猪；怀孕天数 = 配种态母猪；后备周龄 = 后备状态母猪；
 * 育肥日龄 = 期末育肥；仔猪日龄 = 期末仔猪。</p>
 *
 * <p>后备周龄、育肥日龄、仔猪日龄与小程序库存分布用同一套分档（{@code IAgeBucketingService}，D-0239），
 * 分档编码就是分段标签，育肥随后台「育肥日龄阶段配置」变化；这里只定义其余三个维度的固定分档。</p>
 */
public final class StockStructureBuckets {

    public static final String UNKNOWN = "UNKNOWN";

    /** 维度编码与中文名；顺序即导出列顺序。 */
    public enum Dimension {
        SOW_STATUS("母猪状态分布"),
        PARITY("生产母猪胎次分布"),
        PREG_DAYS("怀孕天数分布"),
        RESERVE_WEEKS("后备母猪周龄分布"),
        FATTENING_AGE("育肥猪日龄分组"),
        PIGLET_AGE("仔猪日龄分布");

        /** 按出生日龄分档、分档来自公共分档服务的维度。 */
        public boolean ageBased() {
            return this == RESERVE_WEEKS || this == FATTENING_AGE || this == PIGLET_AGE;
        }

        private final String label;

        Dimension(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record Bucket(String code, String label) {}

    private static final Map<Dimension, List<Bucket>> BUCKETS = new LinkedHashMap<>();

    static {
        BUCKETS.put(Dimension.SOW_STATUS, List.of(
            new Bucket("HB", "后备"), new Bucket("PZ", "配种"), new Bucket("FM", "分娩"),
            new Bucket("DN", "断奶"), new Bucket("KH", "空怀"), new Bucket("FQ", "返情"),
            new Bucket("LC", "流产"), new Bucket(UNKNOWN, "状态未知")));
        BUCKETS.put(Dimension.PARITY, List.of(
            new Bucket("P0", "0 胎（已配未产）"), new Bucket("P1", "1 胎"), new Bucket("P2", "2 胎"),
            new Bucket("P3", "3 胎"), new Bucket("P4", "4 胎"), new Bucket("P5", "5 胎"),
            new Bucket("P6PLUS", "6 胎及以上")));
        BUCKETS.put(Dimension.PREG_DAYS, List.of(
            new Bucket("D0_30", "0~30 天"), new Bucket("D31_60", "31~60 天"), new Bucket("D61_90", "61~90 天"),
            new Bucket("D91_115", "91~115 天"), new Bucket("D116PLUS", "115 天以上"),
            new Bucket(UNKNOWN, "无配种记录")));
    }

    private StockStructureBuckets() {
    }

    public static List<Bucket> buckets(Dimension dimension) {
        return BUCKETS.get(dimension);
    }

    /** 以全部分档为键、0 为值的有序计数表。 */
    public static Map<String, Integer> emptyCounts(Dimension dimension) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        buckets(dimension).forEach(bucket -> counts.put(bucket.code(), 0));
        return counts;
    }

    public static String sowStatus(String status) {
        return switch (status == null ? "" : status) {
            case "HB", "PZ", "FM", "DN", "KH", "FQ", "LC" -> status;
            default -> UNKNOWN;
        };
    }

    public static String parity(int parity) {
        return parity >= 6 ? "P6PLUS" : "P" + Math.max(parity, 0);
    }

    /** 怀孕天数 = 统计日 − 最近一次配种日（配种当天为 0 天）。 */
    public static String pregnancyDays(Integer days) {
        if (days == null || days < 0) {
            return UNKNOWN;
        }
        if (days <= 30) {
            return "D0_30";
        }
        if (days <= 60) {
            return "D31_60";
        }
        if (days <= 90) {
            return "D61_90";
        }
        return days <= 115 ? "D91_115" : "D116PLUS";
    }



}
