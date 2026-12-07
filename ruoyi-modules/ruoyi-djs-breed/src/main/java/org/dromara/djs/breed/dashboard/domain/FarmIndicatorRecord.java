package org.dromara.djs.breed.dashboard.domain;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.io.Serial;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 养殖农场日数据记录实体（BRD-STAT-001，表 {@code t_farm_indicator_record}）。
 *
 * <p>每个 tenant_id + stat_date 一行；由 {@link org.dromara.djs.breed.dashboard.job.DashboardAggregateJob}
 * 每晚跑批落盘 T-1 全量养殖日指标（UPSERT 幂等）。mp「种猪场活动统计」读历史 + 落盘数据。</p>
 *
 * <p><b>与实时端点的关系</b>：今日实时聚合仍走 {@code DashboardServiceImpl.getDailyOverview} 等
 * 实时方法（保持不动），本表供历史 + 定时落盘用，两套并存。</p>
 *
 * <p>字段逐字对齐邓博 admin 测试表 row10。</p>
 *
 * @author djs
 * @since BRD-STAT-001
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_farm_indicator_record")
public class FarmIndicatorRecord extends TenantEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId
    private Long id;

    /** 统计日期（T-1）。 */
    private LocalDate statDate;

    // ---- 当日事件类（头数） ----
    /** 分娩母猪数（当日分娩记录的母猪数）。 */
    private Integer farrowSowCount;
    /** 配种母猪数（当日配种记录的母猪数）。 */
    private Integer breedingSowCount;
    /** 断奶母猪数（当日断奶记录的母猪数）。 */
    private Integer weaningSowCount;
    /** 返空流母猪数（当日返空流记录数）。 */
    private Integer abnormalSowCount;
    /** 引种母猪数（当日内外部引种头数）。 */
    private Integer introduceSowCount;
    /** 引种公猪数（当日外部引种公猪头数，external AND pig_sex='M'）。定时重算，ALWAYS 覆盖旧值。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer introduceBoarCount;
    /** 查情不配种数（当日查情但 3 日内未配种的母猪数）。 */
    private Integer heatNoBreedCount;
    /** 死亡猪只数（当日 DIE 事件数）。 */
    private Integer deathPigCount;
    /** 淘汰猪只数（当日 ELIMINATE 事件数）。 */
    private Integer cullingPigCount;
    /** 产仔数（当日总产仔数 SUM total_born）。 */
    private Integer totalBornCount;
    /** 活仔数（当日总活仔数 SUM live_born）。 */
    private Integer liveBornCount;
    /** 仔猪打标数（当日打标记录数）。 */
    private Integer pigletTagCount;
    /** 断奶仔猪数（当日断奶头数 SUM weaned_count）。 */
    private Integer weanedPigletCount;
    /** 生长记录数（当日生长记录录入数）。 */
    private Integer growthRecordCount;
    /** 阉割猪只数（当日 CASTRATE 事件数）。 */
    private Integer castratePigCount;
    /** 用药猪只数（当日有用药记录的猪只数 DISTINCT pig_id）。 */
    private Integer medicatedPigCount;
    /** 出栏猪只数量（当日出栏头数）。 */
    private Integer marketingPigCount;
    /** 死亡肥猪数（当日 DIE 且 pig_type=fattening）。 */
    private Integer deathFatteningCount;
    /** 死亡种母猪数（当日 DIE 且 pig_type=sow）。 */
    private Integer deathSowCount;
    /** 死亡仔猪数（当日 DIE 且 pig_type=piglet）。 */
    private Integer deathPigletCount;

    // ---- 当日出栏/生长重量类 ----
    /** 平均出栏重（出栏总重/出栏头数）。 */
    private BigDecimal avgMarketingWeight;
    /** 出栏总重（当日出栏猪只总重）。 */
    private BigDecimal marketingWeight;
    /** 当日断奶仔猪总重 kg（Σ t_farm_pig_weaning_detail.weight，按断奶日期归日；甲方 V6 行239）。 */
    private BigDecimal weanTotalWeight;
    /**
     * 当日出栏猪只在断奶时的总重 kg —— 净增重的被减数（净增重 = 同集合出栏总重 − 本列）。
     *
     * <p>行239 把 {@code weanTotalWeight} 征用为「当日断奶仔猪总重」之后，这一项另立一列，
     * 否则净增重/日增重只剩计算结果、日后无法从表里复算（D-0101）。</p>
     */
    private BigDecimal marketingWeanWeight;
    /** 生长总天数（Σ 当日出栏猪 出栏日−出生日+1；出生日为空的外购猪跳过累加）。 */
    private Integer growthTotalDays;
    /** 饲养总天数（Σ 当日出栏猪 出栏日−断奶日+1）；日增重分母。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer feedTotalDays;
    /** 净增重（出栏总重−断奶总重）。 */
    private BigDecimal netGainWeight;
    /** 日增重（净增重/饲养总天数）。 */
    private BigDecimal dailyGainWeight;
    /** 平均背膘厚（当日出栏猪背膘厚之和/有背膘的肥猪数）。 */
    private BigDecimal avgBackfatThickness;

    // ---- 期末存栏快照类（T-1 当日 current_status 快照） ----
    /** 期末生产母猪头数（期末非后备非终止种母猪存栏）。 */
    private Integer endProductionSowCount;
    /** 期末种公猪数。 */
    private Integer endBoarCount;
    /** 期末肥猪头数。 */
    private Integer endFatteningCount;
    /** 期末仔猪头数。 */
    private Integer endPigletCount;
    /** 期末后备猪头数（种母猪 HB）。 */
    private Integer endReserveCount;
    /** 期末 230 日龄以上后备猪头数。 */
    @TableField("end_reserve_230_count")  // MP 默认会把 230 拼成 end_reserve230_count，与迁移列名不符，显式指定
    private Integer endReserve230Count;
    /** 期末非生产状态母猪头数（空怀/返情/流产/断奶）。 */
    private Integer endNonprodSowCount;

    // ---- 配种批次回溯 ----
    /**
     * 当年配种批次分娩头数（分娩日 − sow_breed_to_farrow_days 落当年则累加；该配置缺省 114）。
     *
     * <p>⚠️ 与年表 {@code year_batch_farrow_count} <b>同名不同义</b>：年表那列现在是
     * {@code t_farm_farrowing_rate} 全年「分娩日期非空且 ≤ 预估分娩日」的行数（D-0091/D-0092），
     * 不是本列的 Σ。两者别按名字互推。</p>
     */
    private Integer yearBatchFarrowCount;

    // ---- NPD（甲方 V6 行261） ----
    /** 日NPD天数（期末非生产状态母猪头数 + 妊娠损失天数）。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer npdDays;

    /**
     * 妊娠损失天数（D-0096）= 当天由配种 PZ 转出为 返情/空怀/流产/死亡/淘汰 的母猪，
     * Σ 其在 PZ 状态的停留天数。日/月/年 NPD 分子计入这一项（D-0129）、PSY 分子减这一项（D-0100）。
     * 定时重算，ALWAYS 覆盖旧值。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer pregLossDays;

    // ---- 妊娠相关（row227 / row228） ----
    /**
     * 日分娩猪只妊娠天数（Σ当日分娩母猪 分娩日−配种日）—— 甲方 row227 单独要的统计列。定时重算，ALWAYS 覆盖旧值。
     *
     * <p>⚠️ <b>不是</b> PSY 的分子。甲方 2026-09-16 澄清 PSY 式里的「日妊娠天数」指的是
     * {@link #pregnantSowCount}（当天有多少头怀着），与本列是两个量：本列在母猪分娩那天把她整个孕期
     * 一次性计入，{@code pregnantSowCount} 是她怀孕期间每天计一天。</p>
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer farrowGestationDays;

    /**
     * 当日在怀母猪头数（快照 current_status='PZ' 的种母猪，不按判定节点截断）；年表 PSY 分子按本列 Σ 回读。
     * 定时重算，ALWAYS 覆盖旧值。
     *
     * <p>PZ = 配种后未分娩那一段（状态机 BREED → PZ、FARROW: PZ → FM），正是「当天怀着」；
     * FM（哺乳）已分娩不计。Σ日本列 = 妊娠头日。配种已超判定节点仍挂 PZ 的照常计入（D-0082），
     * 结论滞后属数据完整度问题，由聚合告警提示补录、不在本列纠偏。</p>
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer pregnantSowCount;

    /** 前一自然日的期末生产母猪存栏，缺日报为 null。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer beginProductionSowCount;

    /** 前一自然日的期末育肥猪存栏，缺日报为 null。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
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
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer farrowDeadBornCount;

    /** 分娩木乃伊数。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer farrowMummyBornCount;

    /** 分娩畸形数。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer farrowDeformedBornCount;

    /** 分娩弱仔处死数。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer farrowWeakCulledCount;

    /** 分娩留养弱仔数（弱仔留养公 + 母，按分娩日）。 */
    private Integer farrowWeakRaisedCount;

    /** 日末总存栏（当日收盘快照全部在场猪只，缺快照为 null）。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer totalStockCount;

    /** 有效断奶仔猪日龄合计（天）。 */
    private Integer weanAgeDaysSum;

    /** 有效断奶仔猪日龄头数。 */
    private Integer weanAgeValidCount;

    /** 平均断奶及进栏日龄（天）。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal avgWeanAgeDays;

    /** 逐头有效断奶称重合计（kg）。 */
    private BigDecimal weanValidWeightSum;

    /** 逐头有效断奶称重头数。 */
    private Integer weanWeightValidCount;

    /** 进栏均重（kg/头）。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal avgEntryWeight;

    /** 软删标志（业务表必含）。 */
    @TableLogic
    private String delFlag;
    /** 软删唯一标识。 */
    private Long delUnique;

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
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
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

    /** 死亡仔猪数（按死亡时猪型归群，与月表第 77 行同一计算）。 */
    private Integer pigletDeathCount;

    /** 死亡育肥猪数（与月表第 81 行分子同一计算）。 */
    private Integer fatteningDeathCount;

    /** 淘汰育肥猪数（与月表第 82 行分子同一计算）。 */
    private Integer fatteningCullCount;

    /** 出栏育肥猪（有断奶日期和断奶重）的出栏重 − 断奶重合计，kg。 */
    private BigDecimal marketingNetGainKg;

    /** 同一批猪的出栏日 − 断奶日 + 1 合计。 */
    private Integer marketingGainDays;

    /** 日增重 g/天（净增重 × 1000 ÷ 饲养天数）；没有可算的猪为 null。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal avgDailyGainGrams;
}
