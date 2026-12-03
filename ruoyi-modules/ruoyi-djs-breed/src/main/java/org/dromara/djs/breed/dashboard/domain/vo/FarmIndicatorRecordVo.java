package org.dromara.djs.breed.dashboard.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.djs.breed.dashboard.domain.FarmIndicatorRecord;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 养殖农场日数据记录出参（BRD-STAT-001，{@code t_farm_indicator_record} 的镜像）。
 *
 * <p>按 stat_date 范围查询的只读端点出参；mp/admin 看历史日表用。字段逐字对齐 row10。</p>
 *
 * @author djs
 * @since BRD-STAT-001
 */
@Data
@AutoMapper(target = FarmIndicatorRecord.class)
public class FarmIndicatorRecordVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键。 */
    private Long id;

    /** 统计日期。 */
    private LocalDate statDate;

    /** 前一自然日的期末生产母猪存栏，缺日报为 null。 */
    private Integer beginProductionSowCount;

    /** 前一自然日的期末育肥猪存栏，缺日报为 null。 */
    private Integer beginFatteningCount;

    /** 当日新进入育肥群的个体头数。 */
    private Integer newFatteningCount;

    /** 窝均活仔数，分子 liveBornCount，分母 farrowSowCount。 */
    private BigDecimal avgLiveBornPerLitter;

    /** 同猪取最后一次有效死淘操作后归日。 */
    private Integer deathCullCount;

    /** 全部猪用饲喂重量（kg）。 */
    private BigDecimal feedWeightKg;

    /** 猪用有机果蔬饲喂重量（kg）。 */
    private BigDecimal organicFeedWeightKg;

    /** 当日猪用仓库饲喂中有商品但无法折算 kg 的条数（含单位缺失）。 */
    private Integer nonKgFeedRecordCount;

    /** 同一次配种取最早有效妊娠损失后归日，同猪同日去重。 */
    private Integer pregnancyLossCount;

    /** 生产母猪头天数。 */
    private Integer productionSowHeadDays;

    /** 育肥猪头天数。 */
    private Integer fatteningHeadDays;

    /** 后备首配转生产母猪头数。 */
    private Integer newProductionSowCount;

    /** 返情母猪去重头数。 */
    private Integer returnHeatCount;

    /** 空怀母猪去重头数。 */
    private Integer emptySowCount;

    /** 流产母猪去重头数。 */
    private Integer abortionCount;

    /** 分娩死胎数。 */
    private Integer farrowDeadBornCount;

    /** 分娩木乃伊数。 */
    private Integer farrowMummyBornCount;

    /** 分娩畸形数。 */
    private Integer farrowDeformedBornCount;

    /** 分娩弱仔处死数。 */
    private Integer farrowWeakCulledCount;

    /** 分娩留养弱仔数（弱仔留养公 + 母）。 */
    private Integer farrowWeakRaisedCount;

    /** 日末总存栏，缺快照为 null。 */
    private Integer totalStockCount;

    /** 有效断奶仔猪日龄合计（天）。 */
    private Integer weanAgeDaysSum;

    /** 有效断奶仔猪日龄头数。 */
    private Integer weanAgeValidCount;

    /** 平均断奶及进栏日龄（天）。 */
    private BigDecimal avgWeanAgeDays;

    /** 逐头有效断奶称重合计（kg）。 */
    private BigDecimal weanValidWeightSum;

    /** 逐头有效断奶称重头数。 */
    private Integer weanWeightValidCount;

    /** 进栏均重（kg/头）。 */
    private BigDecimal avgEntryWeight;

    // ---- 当日事件类（头数） ----
    /** 分娩母猪数。 */
    private Integer farrowSowCount;
    /** 配种母猪数。 */
    private Integer breedingSowCount;
    /** 断奶母猪数。 */
    private Integer weaningSowCount;
    /** 返空流母猪数。 */
    private Integer abnormalSowCount;
    /** 引种母猪数。 */
    private Integer introduceSowCount;
    /** 查情不配种数。 */
    private Integer heatNoBreedCount;
    /** 死亡猪只数。 */
    private Integer deathPigCount;
    /** 淘汰猪只数。 */
    private Integer cullingPigCount;
    /** 产仔数。 */
    private Integer totalBornCount;
    /** 活仔数。 */
    private Integer liveBornCount;
    /** 仔猪打标数。 */
    private Integer pigletTagCount;
    /** 断奶仔猪数。 */
    private Integer weanedPigletCount;
    /** 生长记录数。 */
    private Integer growthRecordCount;
    /** 阉割猪只数。 */
    private Integer castratePigCount;
    /** 用药猪只数。 */
    private Integer medicatedPigCount;
    /** 出栏猪只数量。 */
    private Integer marketingPigCount;
    /** 死亡肥猪数。 */
    private Integer deathFatteningCount;
    /** 死亡种母猪数。 */
    private Integer deathSowCount;
    /** 死亡仔猪数。 */
    private Integer deathPigletCount;

    // ---- 当日出栏/生长重量类 ----
    /** 平均出栏重。 */
    private BigDecimal avgMarketingWeight;
    /** 出栏总重。 */
    private BigDecimal marketingWeight;
    /** 当日断奶仔猪总重 kg（Σ断奶明细 weight）。 */
    private BigDecimal weanTotalWeight;
    /** 当日出栏猪只在断奶时的总重 kg（净增重被减数）。 */
    private BigDecimal marketingWeanWeight;
    /** 生长总天数。 */
    private Integer growthTotalDays;
    /** 净增重。 */
    private BigDecimal netGainWeight;
    /** 日增重。 */
    private BigDecimal dailyGainWeight;
    /** 平均背膘厚。 */
    private BigDecimal avgBackfatThickness;

    // ---- 期末存栏快照类 ----
    /** 期末生产母猪头数。 */
    private Integer endProductionSowCount;
    /** 期末种公猪数。 */
    private Integer endBoarCount;
    /** 期末肥猪头数。 */
    private Integer endFatteningCount;
    /** 期末仔猪头数。 */
    private Integer endPigletCount;
    /** 期末后备猪头数。 */
    private Integer endReserveCount;
    /** 期末 230 日龄以上后备猪头数。 */
    private Integer endReserve230Count;
    /** 期末非生产状态母猪头数。 */
    private Integer endNonprodSowCount;
    /** 日末妊娠母猪存栏（配种后未分娩，含未孕检）。 */
    private Integer pregnantSowCount;
    /** 当日非生产天数（期末非生产母猪头数 + 当日妊娠损失天数）。 */
    private Integer npdDays;

    // ---- 配种批次回溯 ----
    /** 当年配种批次分娩头数。 */
    private Integer yearBatchFarrowCount;

    // ---- D-0238 日度基数（与月表同一计算，区间取当天） ----
    /** 当日重复配种母猪数。 */
    private Integer repeatBreedingSowCount;
    /** 进场至首配天数合计。 */
    private Integer entryFirstBreedDaysSum;
    /** 进场至首配有效头数。 */
    private Integer entryFirstBreedValidCount;
    /** 后备初配日龄合计。 */
    private Integer reserveFirstBreedAgeDaysSum;
    /** 后备初配日龄有效头数。 */
    private Integer reserveFirstBreedAgeValidCount;
    /** 断配天数合计。 */
    private Integer weanBreedDaysSum;
    /** 断配有效头数。 */
    private Integer weanBreedValidCount;
    /** 分娩胎次合计。 */
    private Integer farrowParitySum;
    /** 分娩胎次有效窝数。 */
    private Integer farrowParityValidCount;
    /** 活仔数不超过7的窝数。 */
    private Integer smallLiveBornLitterCount;
    /** 健仔数（无健仔记录为 null）。 */
    private Integer healthyBornCount;
    /** 有健仔记录的分娩单总产仔数。 */
    private Integer healthyBornTotalCount;
    /** 怀孕天数合计。 */
    private Integer gestationDaysSum;
    /** 怀孕天数有效窝数。 */
    private Integer gestationValidCount;
    /** 出栏育肥猪日龄合计。 */
    private Integer marketingAgeDaysSum;
    /** 出栏育肥猪日龄有效头数。 */
    private Integer marketingAgeValidCount;
    /** 死亡的生产母猪数。 */
    private Integer productionSowDeathCount;
    /** 淘汰的生产母猪数。 */
    private Integer productionSowCullCount;
    /** 疫苗头次。 */
    private Integer vaccinePigTimes;
    /** 保健头次。 */
    private Integer healthPigTimes;
    /** 治疗头次。 */
    private Integer treatmentPigTimes;
    /** 到预产期的配种批次数（分娩率分母）。 */
    private Integer mateLitterCount;
    /** 其中按期分娩的批次数（分娩率分子）。 */
    private Integer cohortFarrowCount;
    /** 死亡仔猪数（与月表第 77 行同一计算）。 */
    private Integer pigletDeathCount;
    /** 死亡育肥猪数。 */
    private Integer fatteningDeathCount;
    /** 淘汰育肥猪数。 */
    private Integer fatteningCullCount;
    /** 出栏育肥猪净增重合计 kg。 */
    private BigDecimal marketingNetGainKg;
    /** 出栏育肥猪饲养天数合计。 */
    private Integer marketingGainDays;
    /** 日增重 g/天。 */
    private BigDecimal avgDailyGainGrams;
}
