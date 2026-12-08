package org.dromara.djs.warehouse.stat.export;

import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper.DemandLine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一段时间（可限定门店）内的需求类看板指标（D-0237）。
 *
 * <ul>
 *   <li>白条需求扇数：半扇、左半扇、右半扇各计 1 扇，产品名含「整」计 2 扇。</li>
 *   <li>猪肉需求量：kg 单直接计；按份等计件单用产品名或规格里的单份重量（g、kg、斤）折 kg，
 *       解析不出的计入「未折算份数」。</li>
 *   <li>果蔬需求份数不含 kg 单（与果蔬需求满足率一致）；品类数按产品去重，含 kg 单。</li>
 *   <li>果蔬原材料品类数：果蔬需求产品对应的原材料去重，没配原材料的按产品自身计（D-0245）。</li>
 *   <li>其他产品：白条、猪肉、果蔬以外的产品，计件单位与 kg 单分开合计，品类数按产品去重（D-0245）。</li>
 * </ul>
 */
public final class DemandMetrics {

    private static final Pattern UNIT_WEIGHT = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(kg|千克|公斤|g|克|斤)",
        Pattern.CASE_INSENSITIVE);
    /** 与果蔬需求满足率相同：单位去空白、转小写后为 kg 或公斤。 */
    private static final Set<String> KG_UNITS = Set.of("kg", "公斤");

    private BigDecimal vegPortions = BigDecimal.ZERO;
    private final Set<Long> vegProducts = new HashSet<>();
    private final Set<Long> vegMaterials = new HashSet<>();
    private final Set<Long> otherProducts = new HashSet<>();
    private BigDecimal whiteBarSides = BigDecimal.ZERO;
    private BigDecimal porkKg = BigDecimal.ZERO;
    private BigDecimal porkUnconverted = BigDecimal.ZERO;
    private BigDecimal otherPieces = BigDecimal.ZERO;
    private BigDecimal otherKg = BigDecimal.ZERO;

    public void add(DemandLine line) {
        BigDecimal quantity = line.quantity() == null ? BigDecimal.ZERO : line.quantity();
        boolean kg = isKg(line.unit());
        switch (line.belongType() == null ? "" : line.belongType()) {
            case "vegetable" -> {
                vegProducts.add(line.productId());
                vegMaterials.add(line.materialId() == null ? line.productId() : line.materialId());
                if (!kg) {
                    vegPortions = vegPortions.add(quantity);
                }
            }
            case "white_bar" -> whiteBarSides = whiteBarSides.add(
                quantity.multiply(BigDecimal.valueOf(line.productName() != null && line.productName().contains("整") ? 2 : 1)));
            case "pork" -> {
                if (kg) {
                    porkKg = porkKg.add(quantity);
                } else {
                    BigDecimal unitKg = unitWeightKg(line.productName(), line.productSpec());
                    if (unitKg == null) {
                        porkUnconverted = porkUnconverted.add(quantity);
                    } else {
                        porkKg = porkKg.add(quantity.multiply(unitKg));
                    }
                }
            }
            default -> {
                otherProducts.add(line.productId());
                if (kg) {
                    otherKg = otherKg.add(quantity);
                } else {
                    otherPieces = otherPieces.add(quantity);
                }
            }
        }
    }

    /** 写入导出行，字段带 {@code x.} 前缀。 */
    public void putInto(Map<String, Object> values) {
        values.put("x.vegDemandPortions", vegPortions);
        values.put("x.vegDemandSkuCount", vegProducts.size());
        values.put("x.vegDemandMaterialCount", vegMaterials.size());
        values.put("x.otherDemandSkuCount", otherProducts.size());
        values.put("x.whiteBarDemandSides", whiteBarSides);
        values.put("x.porkDemandKg", porkKg.setScale(3, RoundingMode.HALF_UP));
        values.put("x.porkDemandUnconverted", porkUnconverted);
        values.put("x.otherDemandPieces", otherPieces);
        values.put("x.otherDemandKg", otherKg);
    }

    static boolean isKg(String unit) {
        return unit != null && KG_UNITS.contains(unit.trim().toLowerCase(Locale.ROOT));
    }

    /** 产品名优先，其次规格；如「黑毛猪五花肉500g/份」= 0.5 kg，「2斤装」= 1 kg。 */
    static BigDecimal unitWeightKg(String name, String spec) {
        for (String text : new String[] {name, spec}) {
            if (text == null) {
                continue;
            }
            Matcher matcher = UNIT_WEIGHT.matcher(text);
            if (matcher.find()) {
                BigDecimal value = new BigDecimal(matcher.group(1));
                return switch (matcher.group(2).toLowerCase(Locale.ROOT)) {
                    case "g", "克" -> value.movePointLeft(3);
                    case "斤" -> value.divide(BigDecimal.valueOf(2));
                    default -> value;
                };
            }
        }
        return null;
    }
}
