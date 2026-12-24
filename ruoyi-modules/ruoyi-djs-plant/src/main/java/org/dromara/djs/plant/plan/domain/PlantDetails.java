package org.dromara.djs.plant.plan.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.io.Serial;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 种植计划明细实体（PLT-PLAN-001）。
 *
 * <p>对应表 {@code t_plant_plant_details}（V202606071400，30 字段权威 doc/11 §1.8）：</p>
 * <ul>
 *   <li>4 时间字段：{@code beginActualdate} / {@code endActualdate}（种植起止）+ {@code beginHarvestdate} / {@code endHarvestdate}（采摘起止）
 *       由 D10 PLT-WORK-001（mp 农事录入）+ D12 PLT-PICK-001（mp 采摘）触发更新</li>
 *   <li>{@code earliestHarvestdate} / {@code lastHarvestdate}：创建时按 {@code plant_month + plant_period + crop.min/max_cycle} 算</li>
 *   <li>{@code expectedYield}：创建时 {@code plot_area × crop.predicted_per}</li>
 *   <li>{@code actualYield}：D14 CROSS-FLOW-002 采摘累计写入</li>
 *   <li>{@code isPick}：游客采摘活动 flag（PLT-PLAN-002 D10 admin "设为采摘活动" 改 1）</li>
 *   <li>UNIQUE(tenant_id, plant_id, plot_id, plant_month, plant_period, del_unique)：同计划同地块同月同旬不重复</li>
 * </ul>
 *
 * @author djs
 * @since PLT-PLAN-001
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_plant_plant_details")
public class PlantDetails extends TenantEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId
    private Long id;

    /** FK → {@code t_plant_plant_plan.id}。 */
    private Long plantId;

    /** FK → {@code t_plant_plot_info.id}。 */
    private Long plotId;

    /** FK → {@code t_plant_crop_info.id}（冗余，与主表 crop_id 一致）。 */
    private Long cropId;

    /** 计划月份 1-12（xlsx plant_money typo 清理）。 */
    private Integer plantMonth;

    /** 计划阶段 CHAR(2)（字典 {@code djs_plant_period}：05=上旬 / 15=中旬 / 25=下旬）。 */
    private String plantPeriod;

    /** 实际开始种植日期（D10 mp "开始种植"按钮触发）。 */
    private LocalDate beginActualdate;

    /** 实际结束种植日期。 */
    private LocalDate endActualdate;

    /** 实际开始采摘日期（D12 mp 采摘触发）。 */
    private LocalDate beginHarvestdate;

    /** 实际结束采摘日期。 */
    private LocalDate endHarvestdate;

    /** 计划最早采摘日期 = plant_start + crop.min_cycle。 */
    private LocalDate earliestHarvestdate;

    /** 计划最晚采摘日期 = plant_start + crop.max_cycle。 */
    private LocalDate lastHarvestdate;

    /** 种植状态（字典 {@code djs_plant_plan_status}）。 */
    private String plantStatus;

    /** 采摘状态（字典 {@code djs_pick_status}）。 */
    private String harvestStatus;

    /** 地块面积（亩，冗余 from plot.plot_area，方便查询）。 */
    private BigDecimal plotArea;

    /** 预计产量 = plot_area × crop.predicted_per。 */
    private BigDecimal expectedYield;

    /** 预计损失产量（灾害填写）。 */
    private BigDecimal lossYield;

    /** 实际产量（D14 CROSS-FLOW-002 采摘累计）。 */
    private BigDecimal actualYield;

    /** 平均亩产 = actual / area（完成时）。 */
    private BigDecimal averageYield;

    /** 种植班组 FK → {@code t_plant_work_team.id}。 */
    private Long plantBy;

    /** 采摘班组 FK → {@code t_plant_work_team.id}。 */
    private Long harvestBy;

    /** 是否游客采摘活动（字典 {@code djs_yes_no}：1=是 / 2=否）。 */
    private Integer isPick;

    /** DENGBO-R21/R24 采摘活动销售分摊结算轮次：0=未结算(当前批次)，&gt;0=已随第 N 次录入完成参与分摊。 */
    private Integer pickSettleRound;

    /**
     * 是否移栽调整（PLT-TRANSPLANT-REDO-001）：0=否 / 1=是。
     * 1 = 该明细由育苗移栽累计 100%（或手动结束移栽）自动落地生成，{@code plotId}=目标地块。
     * 配合 {@code t_plant_farm_records} 移栽记录（源地块→目标地块+比例）可追溯来源。
     */
    private Integer transplantAdjusted;

    /**
     * 变更类型（字典 {@code djs_plant_change_type}，V6-R36）：
     * {@code mp}=小程序操作（默认）/ {@code admin}=后台调整 / {@code admin_team}=后台班组调整。
     *
     * <p>本表 {@code begin_actualdate IS NOT NULL} 的行即「种植记录」（mp planRecords /
     * admin 地块详情·种植信息 / 作物详情·种植记录 三处同源），本列记录该条种植记录最后
     * 一次由谁改动：mp 端开工/完成写 {@code mp}，admin 端已种植调整写 {@code admin} 或
     * {@code admin_team}。</p>
     */
    private String changeType;

    /**
     * 退茬时间（PLT-ROTATE-ONCE-001）：非空 = 这一茬已退茬，该明细不再进退茬候选。
     *
     * <p><b>为什么需要这个字段</b>：退茬原先只改 {@code plot_info.plot_status=1}，在「这一茬」上不留痕。
     * 上一茬退完后 {@code harvest_status} 仍是 {@code completed}，只要地块被下一茬重新占用并进入采摘
     * （{@code plot_status} 回到 3），退茬候选条件「{@code harvest_status='completed'} AND
     * {@code plot_status=3}」就再次成立 —— 上一茬重新出现在退茬列表，工人再点一次就会把
     * 正在采摘的下一茬连带退掉。</p>
     *
     * <p><b>为什么不靠 {@code t_plant_farm_records} 反查</b>：退茬记录的 {@code plant_id} 会挂错茬
     * （多选页按 {@code plot_id, id} 升序且不按地块去重，同一地块多条已采完明细时工人点到的是旧那条），
     * 反查会把「第二茬的唯一一次退茬」误判成重复。本字段落在明细行上，粒度正是甲方口径
     * 「同一地块同一作物，一次种植计划只能退一次」，无歧义。</p>
     *
     * <p>同一地块连续两次种同一作物时，两条明细各自持有 {@code rotatedAt}，互不影响，各自可退一次。</p>
     */
    private LocalDateTime rotatedAt;

    /** 活动地块采摘完成后的仓库入库收口时间。 */
    private LocalDateTime activityInFinishedAt;

    /** 仅采摘中的普通地块转为活动时记录，保留转换前普通入库来源。 */
    private LocalDateTime activitySwitchedAt;

    /** 活动初始时保留的普通采摘累计重量，用于普通采收历史统计。 */
    private BigDecimal ordinaryYieldBeforeActivity;

    @TableLogic
    private String delFlag;

    private Long delUnique;
}
