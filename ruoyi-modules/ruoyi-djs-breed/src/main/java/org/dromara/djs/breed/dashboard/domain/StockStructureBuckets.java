package org.dromara.djs.breed.dashboard.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 养殖日末存栏结构的维度与分档（D-0235 / D-0236，分档沿用甲方看板 V1）。
 *
 * <p>每个维度都带兜底档（未知、超出看板范围），保证各档之和等于对应猪群的日末存栏：
 * 母猪状态 = 全部母猪；胎次 = 生产母猪；怀孕天数 = 配种态母猪；后备周龄 = 后备母猪存栏；
 * 育肥日龄 = 期末育肥；仔猪日龄 = 期末仔猪。</p>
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
        BUCKETS.put(Dimension.RESERVE_WEEKS, List.of(
            new Bucket("W0_4", "≤4 周"), new Bucket("W5_8", "5~8 周"), new Bucket("W9_12", "9~12 周"),
            new Bucket("W13_16", "13~16 周"), new Bucket("W17PLUS", "16 周以上"),
            new Bucket(UNKNOWN, "入群日期未知")));
        BUCKETS.put(Dimension.FATTENING_AGE, List.of(
            new Bucket("A0_25", "26 天以下"), new Bucket("A26_55", "26~55 天"), new Bucket("A56_85", "56~85 天"),
            new Bucket("A86_115", "86~115 天"), new Bucket("A116_145", "116~145 天"),
            new Bucket("A146_175", "146~175 天"), new Bucket("A176PLUS", "176 天以上"),
            new Bucket(UNKNOWN, "出生日期未知")));
        BUCKETS.put(Dimension.PIGLET_AGE, List.of(
            new Bucket("A0_6", "0~6 天"), new Bucket("A7_13", "7~13 天"), new Bucket("A14_20", "14~20 天"),
            new Bucket("A21_25", "21~25 天"), new Bucket("A26PLUS", "25 天以上"),
            new Bucket(UNKNOWN, "出生日期未知")));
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

    /** 后备周龄按进入后备群的天数折周：28 天以内为「≤4 周」，依此类推。 */
    public static String reserveWeeks(LocalDate entryDate, LocalDate day) {
        if (entryDate == null || entryDate.isAfter(day)) {
            return UNKNOWN;
        }
        long days = ChronoUnit.DAYS.between(entryDate, day);
        if (days <= 28) {
            return "W0_4";
        }
        if (days <= 56) {
            return "W5_8";
        }
        if (days <= 84) {
            return "W9_12";
        }
        return days <= 112 ? "W13_16" : "W17PLUS";
    }

    /** 育肥猪日龄 = 统计日 − 出生日期。 */
    public static String fatteningAge(LocalDate birthDate, LocalDate day) {
        if (birthDate == null || birthDate.isAfter(day)) {
            return UNKNOWN;
        }
        long age = ChronoUnit.DAYS.between(birthDate, day);
        if (age < 26) {
            return "A0_25";
        }
        if (age <= 55) {
            return "A26_55";
        }
        if (age <= 85) {
            return "A56_85";
        }
        if (age <= 115) {
            return "A86_115";
        }
        if (age <= 145) {
            return "A116_145";
        }
        return age <= 175 ? "A146_175" : "A176PLUS";
    }

    /** 仔猪日龄 = 统计日 − 出生日期。 */
    public static String pigletAge(LocalDate birthDate, LocalDate day) {
        if (birthDate == null || birthDate.isAfter(day)) {
            return UNKNOWN;
        }
        long age = ChronoUnit.DAYS.between(birthDate, day);
        if (age <= 6) {
            return "A0_6";
        }
        if (age <= 13) {
            return "A7_13";
        }
        if (age <= 20) {
            return "A14_20";
        }
        return age <= 25 ? "A21_25" : "A26PLUS";
    }
}
