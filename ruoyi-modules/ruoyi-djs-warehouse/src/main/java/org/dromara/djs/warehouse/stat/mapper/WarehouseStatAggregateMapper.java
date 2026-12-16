package org.dromara.djs.warehouse.stat.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 仓库统计聚合查询 Mapper（WMS-STAT-001，over 各源表，compute-then-store）。
 *
 * <p>每个 @Select 返回某自然日（或月）的单指标聚合值，service 端组装成日表/作物日表/月表行。
 * 所有 @Select 含聚合，WHERE 显式带 {@code tenant_id}（多租户拦截器对自定义聚合不保证注入）。
 * 日期列均为 DATETIME，按 {@code DATE(col) = #{statDate}} 截到自然日。</p>
 *
 * <h3>源表 → 指标映射</h3>
 * <ul>
 *   <li>{@code t_warehouse_bar_info} + {@code t_warehouse_outsource_pig} + 燎毛产出白条入库流水：猪肉段指标，
 *       全部按<b>接收 cohort</b>（燎毛间接收日 {@code DATE(COALESCE(arrive_time, in_time))}）取，一头猪只属于一天
 *       —— 屠宰头数 / 送宰总重·均重 / 接收重量·均重 / 白条总重·均重 / 屠宰出品率 / 白条出品率（D-0140）；
 *       另有处理完成 cohort（{@code finish_time}）→ 处理完成头数 / 其接收重量之和（两个诊断列）</li>
 *   <li>{@code t_warehouse_pig_cut_record}：分割扇数 / 分割领用重（pickup_time + pickup_weight）</li>
 *   <li>{@code t_warehouse_stock_flow} {@code flow_type='cut_out_in'}：按分割单领用日归集产出</li>
 *   <li>{@code t_warehouse_loss_flow}：损耗按 loss_type 取，分割损耗通过来源单归领用日</li>
 *   <li>{@code t_warehouse_vegetable_handle}：毛菜称量 / 发往月台（picked / send_platform，pick_start_time）</li>
 *   <li>{@code t_warehouse_handle_record}：作物维度采摘 / 发往月台（按 crop_id GROUP，handle_time）</li>
 *   <li>{@code t_warehouse_feed_log}：作物维度饲喂量（权威台账，毛菜间 + 仓库领用两路径，按 crop_id GROUP，feed_date）</li>
 *   <li>{@code t_warehouse_veg_receive}：月台接收（receive_type=1 自产，receive_time）</li>
 *   <li>{@code t_warehouse_stock_flow}：生产领用 / 生产退回（prod_pick_out / prod_return_in，flow_date）</li>
 *   <li>{@code t_warehouse_loss_flow}：作物维度损耗（veg_handle_loss 经 plot→crop；production_loss/manual_loss 经 product_id→作物主产品）</li>
 * </ul>
 *
 * @author djs
 * @since WMS-STAT-001
 */
@Mapper
public interface WarehouseStatAggregateMapper {

    // ============================================================
    //  仓库日表（row16）源聚合
    // ============================================================

    /**
     * 猪肉段当日指标的唯一取数口：<b>当日接收</b>的那批猪（接收 cohort，D-0140）。
     *
     * <p>一头猪只属于一天 —— 它在燎毛间的接收日 {@code DATE(COALESCE(arrive_time, in_time))}。
     * {@code arrive_time} 是首个燎毛产品入库那一刻、只写第一次（{@code BarInfoMapper#updateBurnProgress}
     * / 旧称重入口）；同一头猪第二个半扇隔天才处理，它的白条重量仍归到接收那天，不会落到新日期里。</p>
     *
     * <ul>
     *   <li>{@code receivedCount}：当日接收头数（屠宰头数 / 送宰均重 / 接收均重 / 白条均重共用的分母）</li>
     *   <li>{@code baseWeight}：Σ 出栏重量（自养 {@code marketing_weight}；外购镜像行经 {@code bar_id} 反查
     *       {@code outsource_pig.pig_weight}，有送宰日期优先 + id 定序）</li>
     *   <li>{@code arriveWeight}：Σ 接收重量 {@code arrive_weight}（已录产品的累计接收重量）</li>
     *   <li>{@code barWeight}：Σ 这批猪的白条产品重量 —— 燎毛产出入库流水 {@code slaughter_burn / IN} ×
     *       {@code belong_type='white_bar'}，按猪归集、不看流水日期；重量调整会就地改写该流水，读到的就是调整后的值。
     *       流水有耳号按耳号对猪，外购等无耳号的按 {@code white_bar_no → product_inhouse.white_bar_id} 对猪
     *       （在库表行发走后只软删，不过滤 del_flag 才找得回）</li>
     *   <li>{@code rateArrive} / {@code rateBase} / {@code barYieldNumer}：完整接收批次的接收、出栏、白条总重，
     *       沿用完整批次的重量基数；白条出品率遇缺源出栏重的日批次无可比值</li>
     * </ul>
     */
    @Select("""
        SELECT COUNT(*)                                                         AS receivedCount,
               COUNT(CASE WHEN t.baseWeight IS NULL OR t.baseWeight <= 0 THEN 1 END) AS missingBaseCount,
               COALESCE(SUM(t.baseWeight), 0)                                   AS baseWeight,
               COALESCE(SUM(t.arriveWeight), 0)                                 AS arriveWeight,
               COALESCE(SUM(t.barWeight), 0)                                    AS barWeight,
               COALESCE(SUM(t.arriveWeight), 0)                                 AS rateArrive,
               COALESCE(SUM(t.baseWeight), 0)                                   AS rateBase,
               COALESCE(SUM(t.barWeight), 0)                                    AS barYieldNumer
        FROM (
          SELECT b.arrive_weight AS arriveWeight,
                 CASE WHEN b.buy_date IS NULL THEN b.marketing_weight
                      ELSE (SELECT op.pig_weight FROM t_warehouse_outsource_pig op
                             WHERE op.bar_id = b.bar_id AND op.del_flag = '0'
                               AND op.tenant_id = #{tenantId}
                             ORDER BY (op.slaughter_date IS NULL), op.id LIMIT 1)
                 END AS baseWeight,
                 (SELECT SUM(f.change_quantity)
                    FROM t_warehouse_stock_flow f
                    JOIN t_warehouse_product_info p
                      ON p.id = f.product_id AND p.tenant_id = f.tenant_id
                   WHERE f.del_flag = '0' AND f.tenant_id = b.tenant_id
                     AND f.inout_type = 'IN'
                     AND f.flow_type = 'slaughter_burn'
                     AND p.belong_type = 'white_bar'
                     AND (f.ear_no = b.ear_no
                          OR ((f.ear_no IS NULL OR f.ear_no = '')
                              AND EXISTS (SELECT 1 FROM t_warehouse_product_inhouse ih
                                           WHERE ih.white_bar_no = f.white_bar_no
                                             AND ih.tenant_id = f.tenant_id
                                             AND ih.white_bar_id = b.id)))) AS barWeight
          FROM t_warehouse_bar_info b
          WHERE b.del_flag = '0' AND b.tenant_id = #{tenantId}
            AND b.in_method = 1 AND b.arrive_weight IS NOT NULL
            AND DATE(COALESCE(b.arrive_time, b.in_time)) = #{statDate}
        ) t
        """)
    Map<String, Object> selectReceivedCohortAgg(@Param("tenantId") String tenantId,
                                                @Param("statDate") String statDate);

    /**
     * 处理完成 cohort（当日 {@code bar.finish_time} 落当天的那批猪，下称 F）的两个诊断量。
     *
     * <ul>
     *   <li>{@code finishedCount} = 当日处理完成头数（{@code t_warehouse_bar_info} 一行 = 一头猪）。</li>
     *   <li>{@code finishedArriveWeight} = Σ arrive_weight over F。</li>
     * </ul>
     *
     * <p>两个量只落盘、<b>不参与任何比率或均值</b>：猪肉段的指标全部由 {@link #selectReceivedCohortAgg}
     * （接收 cohort）提供。它们记的是「这一天有几头猪走完了燎毛间」，与接收是两件事（同一头猪可以在
     * A 日接收、B 日才点处理完成）。</p>
     *
     * <p>{@code finish_time} 只在 finishBurn 的状态推进里写一次、之后不变，所以本聚合可复现；
     * 没进过燎毛间的白条永远 {@code finish_time IS NULL}，天然落不进任何一天。</p>
     *
     * @return 单行 {@code {finishedCount, finishedArriveWeight}}
     */
    @Select("""
        SELECT COUNT(*)                         AS finishedCount,
               COALESCE(SUM(b.arrive_weight), 0) AS finishedArriveWeight
        FROM t_warehouse_bar_info b
        WHERE b.del_flag = '0' AND b.tenant_id = #{tenantId}
          AND DATE(b.finish_time) = #{statDate}
        """)
    Map<String, Object> selectFinishedAgg(@Param("tenantId") String tenantId, @Param("statDate") String statDate);



    /** 从本年首次接收的猪中，统计截至报表日已完成的头数。 */
    @Select("""
        SELECT COUNT(*) AS receivedCount,
               COUNT(CASE WHEN b.finish_time < DATE_ADD(#{statDate}, INTERVAL 1 DAY) THEN 1 END) AS completedCount
        FROM t_warehouse_bar_info b
        WHERE b.del_flag = '0' AND b.tenant_id = #{tenantId}
          AND b.in_method = 1 AND b.arrive_weight IS NOT NULL
          AND COALESCE(b.arrive_time, b.in_time) >= MAKEDATE(YEAR(#{statDate}), 1)
          AND COALESCE(b.arrive_time, b.in_time) < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
        """)
    Map<String, Object> selectSlaughterYtdCompletion(@Param("tenantId") String tenantId,
                                                     @Param("statDate") String statDate);

    /** 日末已接收未完成的猪，跨年仍计入。 */
    @Select("""
        SELECT COUNT(*)
        FROM t_warehouse_bar_info b
        WHERE b.del_flag = '0' AND b.tenant_id = #{tenantId}
          AND b.in_method = 1 AND b.arrive_weight IS NOT NULL
          AND COALESCE(b.arrive_time, b.in_time) < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
          AND (b.finish_time IS NULL OR b.finish_time >= DATE_ADD(#{statDate}, INTERVAL 1 DAY))
        """)
    int countPendingSlaughter(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 按领用日统计分割扇数，半扇 1、整只 2。 */
    @Select("SELECT COALESCE(SUM(" + WarehouseProductionStatSql.CUT_SIDES + "), 0) " + """
        FROM t_warehouse_pig_cut_record
        WHERE del_flag = '0' AND tenant_id = #{tenantId} AND DATE(pickup_time) = #{statDate}
          AND white_bar_id IS NOT NULL AND out_type = 'cut'
        """)
    BigDecimal countCutBar(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 当日领用、当日日末前完成的白条扇数。 */
    @Select("SELECT COALESCE(SUM(" + WarehouseProductionStatSql.CUT_SIDES + "), 0) " + """
        FROM t_warehouse_pig_cut_record
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND white_bar_id IS NOT NULL AND out_type = 'cut'
          AND pickup_time >= #{statDate} AND pickup_time < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
          AND cut_done_time >= pickup_time AND cut_done_time < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
        """)
    int countCompletedCutSides(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 报表日结束时，已领用但尚未完成的白条扇数。 */
    @Select("SELECT COALESCE(SUM(" + WarehouseProductionStatSql.CUT_SIDES + "), 0) " + """
        FROM t_warehouse_pig_cut_record
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND white_bar_id IS NOT NULL AND out_type = 'cut'
          AND pickup_time < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
          AND (cut_done_time IS NULL OR cut_done_time >= DATE_ADD(#{statDate}, INTERVAL 1 DAY))
        """)
    Integer countPendingCutSides(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 分割损耗流水保留记账日，报表通过分割单归到领用日。 */
    @Select("""
        SELECT COALESCE(SUM(l.loss_weight), 0)
        FROM t_warehouse_pig_cut_record c
        JOIN t_warehouse_loss_flow l ON l.source_biz_id = c.id AND l.tenant_id = c.tenant_id
        WHERE c.tenant_id = #{tenantId} AND c.del_flag = '0' AND c.out_type = 'cut'
          AND c.pickup_time >= #{statDate} AND c.pickup_time < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
          AND l.del_flag = '0' AND l.source_biz_type = 'cut' AND l.loss_type = 'cut_loss'
        """)
    BigDecimal sumCutLossByPickup(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    @Select("""
        SELECT COALESCE(SUM(f.change_quantity), 0)
        FROM t_warehouse_stock_flow f
        JOIN t_warehouse_product_info pi
          ON pi.id = f.product_id AND pi.tenant_id = f.tenant_id AND pi.del_flag = '0'
        WHERE f.tenant_id = #{tenantId} AND f.del_flag = '0'
          AND f.flow_date >= #{statDate} AND f.flow_date < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
          AND
        """ + WarehouseProductionStatSql.RAW_VEG_INBOUND)
    BigDecimal sumVegRawInboundWeight(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    @Select("""
        SELECT COALESCE(SUM(f.change_quantity), 0)
        FROM t_warehouse_stock_flow f
        JOIN t_warehouse_product_info pi
          ON pi.id = f.product_id AND pi.tenant_id = f.tenant_id AND pi.del_flag = '0'
        WHERE f.tenant_id = #{tenantId} AND f.del_flag = '0'
          AND f.flow_date >= #{statDate} AND f.flow_date < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
          AND f.inout_type = 'OT' AND f.flow_type = 'ship_out' AND pi.belong_type = 'vegetable'
        """)
    BigDecimal sumVegDeliveryOutWeight(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    @Select("SELECT " + WarehouseProductionStatSql.VEG_PORTIONS
        + WarehouseProductionStatSql.PRODUCE_FROM + WarehouseProductionStatSql.VEG_PRODUCE_WHERE
        + " AND pp.produce_date = #{statDate}")
    Integer countVegProducedPortions(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 分割白条总重：当日白条出库总重 = Σ cut_record.pickup_weight（pickup_time）。仅计分割领用（out_type='cut'）。 */
    @Select("""
        SELECT COALESCE(SUM(pickup_weight), 0) FROM t_warehouse_pig_cut_record
        WHERE del_flag = '0' AND tenant_id = #{tenantId} AND DATE(pickup_time) = #{statDate}
          AND out_type = 'cut'
        """)
    BigDecimal sumCutBarWeight(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 分割产出重量归到对应白条领用日。 */
    @Select("SELECT COALESCE(SUM(f.change_quantity), 0) "
        + WarehouseProductionStatSql.CUT_OUTPUT_PICKUP_JOIN + WarehouseProductionStatSql.EFFECTIVE_CUT_OUTPUT + """
        AND c.pickup_time >= #{statDate} AND c.pickup_time < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
        """)
    BigDecimal sumCutProductWeight(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 无有效领用单的入库流水按产出业务日单列计数。 */
    @Select("SELECT COUNT(*) "
        + WarehouseProductionStatSql.CUT_OUTPUT_PICKUP_JOIN + WarehouseProductionStatSql.EFFECTIVE_CUT_OUTPUT + """
        AND c.id IS NULL
        AND f.flow_date >= #{statDate} AND f.flow_date < DATE_ADD(#{statDate}, INTERVAL 1 DAY)
        """)
    int countUnmatchedCutOutputs(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 窗口内发生或补录、更正的产出，反查窗口外领用日期；包括已冲销的流水。 */
    @Select("SELECT DISTINCT DATE(c.pickup_time) "
        + WarehouseProductionStatSql.CUT_OUTPUT_PICKUP_JOIN + """
        AND c.pickup_time < #{from}
        AND ((f.flow_date >= #{from} AND f.flow_date < #{until})
          OR (f.create_time >= #{from} AND f.create_time < #{until})
          OR (f.update_time >= #{from} AND f.update_time < #{until}))
        """)
    List<LocalDate> selectEarlierCutOutputPickupDates(@Param("tenantId") String tenantId,
        @Param("from") LocalDate from, @Param("until") LocalDate until);

    /** 补录、更正完成时刻或冲销领用时，同样重算窗口外的原领用日。 */
    @Select("""
        SELECT DISTINCT DATE(pickup_time)
        FROM t_warehouse_pig_cut_record
        WHERE tenant_id = #{tenantId} AND out_type = 'cut' AND pickup_time < #{from}
          AND ((cut_done_time >= #{from} AND cut_done_time < #{until})
            OR (create_time >= #{from} AND create_time < #{until})
            OR (update_time >= #{from} AND update_time < #{until}))
        """)
    List<LocalDate> selectEarlierChangedCutPickupDates(@Param("tenantId") String tenantId,
        @Param("from") LocalDate from, @Param("until") LocalDate until);

    /** 某损耗类型当日总重（防重复计：所有损耗一律从 loss_flow 按 loss_type 取，A#8）。 */
    @Select("""
        SELECT COALESCE(SUM(loss_weight), 0) FROM t_warehouse_loss_flow
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND DATE(loss_date) = #{statDate} AND loss_type = #{lossType}
        """)
    BigDecimal sumLossByType(@Param("tenantId") String tenantId, @Param("statDate") String statDate, @Param("lossType") String lossType);

    /** 仓库 17–19、21、46、47、52：与生产份数使用同一个有效生产身份。 */
    @Select("""
        SELECT COUNT(CASE WHEN standardWeight > 0 THEN 1 END) AS standardCount,
               COUNT(CASE WHEN standardWeight > 0 AND actualWeight > standardWeight * 1.03 THEN 1 END) AS overspecCount,
               COALESCE(SUM(CASE WHEN standardWeight > 0 AND actualWeight > standardWeight * 1.03
                   THEN CAST((actualWeight - standardWeight) * 100 AS DECIMAL(30,15)) / standardWeight END), 0) AS overspecSum,
               COUNT(CASE WHEN standardWeight > 0 AND actualWeight BETWEEN standardWeight AND standardWeight * 1.03
                   THEN 1 END) AS qualifiedCount,
               COUNT(CASE WHEN damaged = 1 THEN 1 END) AS damagedCount,
               COUNT(CASE WHEN damaged = 0 AND standardWeight > 0
                   AND actualWeight BETWEEN standardWeight AND standardWeight * 1.03 THEN 1 END) AS undamagedQualifiedCount
        FROM (
          SELECT pp.product_weight AS actualWeight, pi.material_num AS standardWeight,
                 MAX(CASE WHEN pp.is_damaged = 1 THEN 1 ELSE 0 END) OVER (PARTITION BY
        """ + WarehouseProductionStatSql.VEG_PORTION_KEY + """
                 ) AS damaged,
                 ROW_NUMBER() OVER (PARTITION BY
        """ + WarehouseProductionStatSql.VEG_PORTION_KEY + """
                 ORDER BY pp.id DESC) AS portionRow
        """ + WarehouseProductionStatSql.PRODUCE_FROM + WarehouseProductionStatSql.VEG_PRODUCE_WHERE + """
          AND pp.produce_date = #{statDate}
        ) portions
        WHERE portionRow = 1
        """)
    Map<String, Object> selectVegPackIndicators(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 标损发生在近期时，定位窗口外的生产日；保留软删除行以便更正后清掉旧值。 */
    @Select("""
        SELECT DISTINCT pp.produce_date
        FROM t_warehouse_product_production pp
        JOIN t_warehouse_product_info pi ON pi.tenant_id = pp.tenant_id AND pi.id = pp.product_id
        WHERE pp.tenant_id = #{tenantId} AND pi.product_attr = 1 AND pi.belong_type = 'vegetable'
          AND pp.produce_date < #{from}
          AND ((pp.damage_time >= #{from} AND pp.damage_time < #{until})
            OR (pp.damage_time IS NOT NULL AND pp.update_time >= #{from} AND pp.update_time < #{until}))
        """)
    List<LocalDate> selectEarlierVegDamageDates(@Param("tenantId") String tenantId,
                                               @Param("from") LocalDate from, @Param("until") LocalDate until);

    /** 仓库 22：一条有效 ship_out 出库流水 = 一份实发，出库日和需求日对齐，按产品截断超发。 */
    @Select("""
        SELECT COALESCE(SUM(LEAST(shipped, requested)), 0) AS fulfilled,
               COALESCE(SUM(requested), 0) AS requested,
               COALESCE(SUM(kgExcluded), 0) AS kgExcluded
        FROM (
          SELECT d.product_id,
                 SUM(CASE WHEN LOWER(TRIM(COALESCE(d.product_unit, p.product_unit))) IN ('kg', '公斤')
                     THEN 0 ELSE d.demand_quantity END) AS requested,
                 COUNT(CASE WHEN LOWER(TRIM(COALESCE(d.product_unit, p.product_unit))) IN ('kg', '公斤')
                     THEN 1 END) AS kgExcluded,
                 SUM(CASE WHEN LOWER(TRIM(COALESCE(d.product_unit, p.product_unit))) IN ('kg', '公斤')
                     THEN 0 ELSE (
                         SELECT COUNT(*) FROM t_warehouse_stock_flow f
                         WHERE f.tenant_id = #{tenantId} AND f.demand_id = d.id AND f.product_id = d.product_id
                           AND f.flow_type = 'ship_out' AND f.inout_type = 'OT' AND f.del_flag = '0'
                           AND f.flow_date >= d.demand_date AND f.flow_date < DATE_ADD(d.demand_date, INTERVAL 1 DAY)
                     ) END) AS shipped
          FROM t_warehouse_demand_manage d
          JOIN t_warehouse_product_info p
            ON p.tenant_id = d.tenant_id AND p.id = d.product_id AND p.del_flag = '0'
          WHERE d.tenant_id = #{tenantId} AND d.del_flag = '0'
            AND d.demand_date = #{statDate} AND d.demand_type = 'store' AND d.demand_quantity > 0
            AND d.demand_status IN ('CONFIRMED', 'IN_PRODUCTION', 'PARTIAL_SHIPPED', 'COMPLETED')
            AND p.belong_type = 'vegetable'
          GROUP BY d.product_id
        ) by_product
        """)
    Map<String, Object> selectVegDemandFulfillment(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 窗口外的需求或发货单据发生补录、撤销和更正后，补刷原业务日。 */
    @Select("""
        SELECT DISTINCT d.demand_date
        FROM t_warehouse_demand_manage d
        JOIN t_warehouse_product_info p ON p.tenant_id = d.tenant_id AND p.id = d.product_id
        WHERE d.tenant_id = #{tenantId} AND d.demand_date < #{from}
          AND d.demand_type = 'store' AND p.belong_type = 'vegetable'
          AND ((d.update_time >= #{from} AND d.update_time < #{until}) OR EXISTS (
              SELECT 1 FROM t_warehouse_stock_flow f
              WHERE f.tenant_id = #{tenantId} AND f.demand_id = d.id AND f.product_id = d.product_id
                AND f.flow_type = 'ship_out' AND f.inout_type = 'OT'
                AND f.flow_date >= d.demand_date AND f.flow_date < DATE_ADD(d.demand_date, INTERVAL 1 DAY)
                AND ((f.create_time >= #{from} AND f.create_time < #{until})
                  OR (f.update_time >= #{from} AND f.update_time < #{until}))
          ))
        """)
    List<LocalDate> selectEarlierVegDemandDates(@Param("tenantId") String tenantId,
                                               @Param("from") LocalDate from, @Param("until") LocalDate until);

    /**
     * 某损耗类型当日果蔬(belong_type='vegetable')总重（净菜段专用，row206）。
     * 与全口径 {@link #sumLossByType} 区分：净菜段的生产损耗/录入损耗只算果蔬产品，
     * 不把 pork 的 production_loss（如精瘦肉）计入果蔬指标。
     */
    @Select("""
        SELECT COALESCE(SUM(loss_weight), 0) FROM t_warehouse_loss_flow
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND DATE(loss_date) = #{statDate} AND loss_type = #{lossType}
          AND belong_type = 'vegetable'
        """)
    BigDecimal sumVegLossByType(@Param("tenantId") String tenantId, @Param("statDate") String statDate, @Param("lossType") String lossType);

    /**
     * 毛菜称量总重：当日毛菜处理间「处理完成」地块的毛菜总重 = Σ picked_weight
     * （口径 r103：只计当日处理完成的地块，按 is_finish=1 + 完成日 DATE(pick_end_time) 锚定，
     * 不再按采摘开始 pick_start_time）。
     */
    @Select("""
        SELECT COALESCE(SUM(picked_weight), 0) FROM t_warehouse_vegetable_handle
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND is_finish = 1 AND DATE(pick_end_time) = #{statDate}
        """)
    BigDecimal sumVegWeighWeight(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /**
     * 发往月台果蔬总重：当日实际发往月台重 = Σ handle_record.record_weight（handle_target=2，
     * 按发往动作时间 handle_time 锚定，与作物维 {@link #selectCropHandleAgg} 的发往口径一致）。
     *
     * <p>旧写法读 vegetable_handle.send_platform_weight 按 pick_start_time：地块「早日采摘、当日才
     * 发往月台」时，发往重挂在采摘日、当日漏计（row103#3）。改从 handle_record 按 handle_time 归当日。</p>
     */
    @Select("""
        SELECT COALESCE(SUM(record_weight), 0) FROM t_warehouse_handle_record
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND DATE(handle_time) = #{statDate} AND handle_target = 2
        """)
    BigDecimal sumSendPlatformWeight(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 月台接收果蔬总重：当日 Σ veg_receive.weight（自产 receive_type=1，A#9，receive_time）。 */
    @Select("""
        SELECT COALESCE(SUM(weight), 0) FROM t_warehouse_veg_receive
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND DATE(receive_time) = #{statDate} AND receive_type = 1
        """)
    BigDecimal sumReceivePlatformWeight(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /**
     * 净菜生产段三项库存流水量（row206 果蔬生产损耗残差用，均按果蔬 belong_type='vegetable' 口径）：
     * 领用 {@code prod_pick_out} / 退回 {@code prod_return_in} / 饲喂 {@code feed_out}（change_quantity, flow_date）。
     * <p>饲喂取 {@code stock_flow.feed_out}（从生产领用池出库、天然 ≤ 领用），<b>不是</b> feed_log 的
     * 毛菜间/仓库饲喂。{@code belong_type='vegetable'} = 自产果蔬（外购商品 belong_type 空、包材非 vegetable，
     * 天然排除，符合「只算产品的」）；stock_flow 无 belong_type 列，JOIN 商品主数据按 vegetable 过滤。
     * 与邓博 row38 {@code ProductionLossAggregateMapper} 同源同口径，仅少 GROUP BY（此处日维度整体聚合）。</p>
     *
     * @return 单行 {@code {pickOut, returnIn, feedOut}}
     */
    @Select("""
        SELECT COALESCE(SUM(CASE WHEN sf.flow_type = 'prod_pick_out'  THEN sf.change_quantity ELSE 0 END), 0) AS pickOut,
               COALESCE(SUM(CASE WHEN sf.flow_type = 'prod_return_in' THEN sf.change_quantity ELSE 0 END), 0) AS returnIn,
               COALESCE(SUM(CASE WHEN sf.flow_type IN ('feed_out', 'pick_feed') THEN sf.change_quantity ELSE 0 END), 0) AS feedOut
        FROM t_warehouse_stock_flow sf
        JOIN t_warehouse_product_info p ON p.id = sf.product_id
        WHERE sf.del_flag = '0' AND sf.tenant_id = #{tenantId}
          AND DATE(sf.flow_date) = #{statDate}
          AND p.belong_type = 'vegetable'
          AND sf.flow_type IN ('prod_pick_out', 'prod_return_in', 'feed_out', 'pick_feed')
        """)
    Map<String, Object> selectVegProdFlow(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /**
     * 果蔬打包生产使用量：当日果蔬产品「打包生产」耗用的原料总重（row206，果蔬生产损耗残差减项）。
     * = Σ {@code t_warehouse_product_production.material_consume}（原材料耗用 kg；缺省回退 {@code product_weight}，
     * 二者对果蔬 1:1 相等且均为 kg），按 {@code produce_date} 归当日、JOIN 商品主数据按 {@code belong_type='vegetable'}
     * 过滤（= 自产果蔬产品；外购商品/包材天然排除，符合「只算产品的」）。
     */
    @Select("""
        SELECT COALESCE(SUM(COALESCE(pp.material_consume, pp.product_weight)), 0)
        FROM t_warehouse_product_production pp
        JOIN t_warehouse_product_info p ON p.id = pp.product_id
        WHERE pp.del_flag = '0' AND pp.tenant_id = #{tenantId}
          AND DATE(pp.produce_date) = #{statDate}
          AND p.belong_type = 'vegetable'
        """)
    BigDecimal sumVegProdPackUsage(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    // ============================================================
    //  作物日表（row17）源聚合 —— 按 crop_id 一次性 GROUP，service 端组装
    // ============================================================

    // 已绑定原料的仓库来源可以拆分同一茬。仅从业务日所在的最近一茬取显式绑定；
    // 后续换茬时旧绑定不会抢占该地块的生产流水。
    String EXPLICIT_CROP_SOURCE = """
        SELECT s.id FROM t_warehouse_planting_record s
        WHERE s.tenant_id = #{tenantId} AND s.del_flag = '0'
          AND s.plot_id = sf.plot_id AND s.product_id = sf.product_id
          AND s.plant_date = (
              SELECT MAX(season.plant_date) FROM t_warehouse_planting_record season
              WHERE season.tenant_id = #{tenantId} AND season.del_flag = '0'
                AND season.plot_id = sf.plot_id AND season.plant_date <= #{statDate}
          )
        ORDER BY s.id DESC LIMIT 1
        """;

    /**
     * 排除纯外购地块货（V7 row101）：{@code sf} 这条（产品, 地块）有过外购入库（{@code veg_purchase_in}）、
     * 且从没有过采摘类入库（{@code veg_stock_in} / {@code veg_receive_in}）时不计入作物日表。
     *
     * <p>外购货选了果蔬溯源码后也带 {@code plot_id}，不排除就会按地块种植记录算到该地块的作物头上。
     * 同一（产品, 地块）自产和外购都进过货的照旧计入。用于 {@code sf} 带 {@code product_id} / {@code plot_id}
     * 的流水表与损耗表。</p>
     */
    String NOT_PURCHASE_ONLY_PLOT_GOODS = """
          AND NOT (EXISTS (SELECT 1 FROM t_warehouse_stock_flow x
                            WHERE x.tenant_id = #{tenantId} AND x.del_flag = '0'
                              AND x.product_id = sf.product_id AND x.plot_id = sf.plot_id
                              AND x.flow_type = 'veg_purchase_in')
               AND NOT EXISTS (SELECT 1 FROM t_warehouse_stock_flow h
                                WHERE h.tenant_id = #{tenantId} AND h.del_flag = '0'
                                  AND h.product_id = sf.product_id AND h.plot_id = sf.plot_id
                                  AND h.flow_type IN ('veg_stock_in', 'veg_receive_in')))
        """;

    /**
     * 当日有任意处理记录的作物 ID 列表（不区分地块，只按作物，A#9）。
     * 取毛菜处理、月台接收、饲喂台账和显式绑定来源的生产领用/退回的作物并集。
     *
     * <p>handle_record 支带 {@code record_weight > 0}：0 kg 收口记录（V6 r28/r29/r40/r41 允许提交）
     * 只表示「这块地称重/处理到此为止」，不代表当天真有产出。不过滤会让该作物在 t_warehouse_cropp_record
     * 落一整行全 0 的日报。同链路其它取数点（PICK_DETAIL_SQL / VEG_HANDLE_RECORD_SQL / 绩效 / 看板品种数）
     * 都已按此口径过滤，这里补齐。</p>
     */
    @Select("""
        SELECT DISTINCT crop_id FROM (
          SELECT crop_id FROM t_warehouse_handle_record
          WHERE del_flag = '0' AND tenant_id = #{tenantId} AND DATE(handle_time) = #{statDate} AND crop_id IS NOT NULL
            AND record_weight > 0
          UNION
          SELECT crop_id FROM t_warehouse_veg_receive
          WHERE del_flag = '0' AND tenant_id = #{tenantId} AND DATE(receive_time) = #{statDate}
            AND receive_type = 1 AND crop_id IS NOT NULL
          UNION
          SELECT crop_id FROM t_warehouse_feed_log
          WHERE del_flag = '0' AND tenant_id = #{tenantId} AND DATE(feed_date) = #{statDate} AND crop_id IS NOT NULL
          UNION
          SELECT pr.crop_id FROM t_warehouse_stock_flow sf
          JOIN t_warehouse_planting_record pr ON pr.id = (
        """ + EXPLICIT_CROP_SOURCE + """
          )
          WHERE sf.del_flag = '0' AND sf.tenant_id = #{tenantId} AND DATE(sf.flow_date) = #{statDate}
            AND sf.flow_type IN ('prod_pick_out', 'prod_return_in') AND sf.change_quantity <> 0
        ) t
        """)
    List<Long> selectActiveCropIds(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /**
     * 作物维度毛菜处理聚合（按 crop_id GROUP，handle_record）：
     * 采摘量 = Σ record_type=1 record_weight；发往月台量 = Σ handle_target=2 record_weight。
     * 返 Map(cropId, pickWeight, sendWeight)。
     *
     * <p>饲喂量不在此查：饲喂走权威台账 t_warehouse_feed_log（含毛菜间 + 仓库领用两路径），
     * 由 {@link #selectCropFeedAgg} 单独聚合，避免与采摘/发往月台口径混。</p>
     */
    @Select("""
        SELECT crop_id AS cropId,
               COALESCE(SUM(CASE WHEN record_type = 1 THEN record_weight ELSE 0 END), 0) AS pickWeight,
               COALESCE(SUM(CASE WHEN handle_target = 2 THEN record_weight ELSE 0 END), 0) AS sendWeight
        FROM t_warehouse_handle_record
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND DATE(handle_time) = #{statDate} AND crop_id IS NOT NULL
        GROUP BY crop_id
        """)
    List<Map<String, Object>> selectCropHandleAgg(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /**
     * 作物维度饲喂量（按 crop_id GROUP，权威台账 t_warehouse_feed_log）。
     * feed_log 含 crop_id × feed_date × feed_weight 直列（毛菜间 + 仓库领用饲喂两路径都落本表），
     * 故直接 SUM(feed_weight)，无需经 handle_record / plot 桥接。返 Map(cropId, feedWeight)。
     */
    @Select("""
        SELECT crop_id AS cropId, COALESCE(SUM(feed_weight), 0) AS feedWeight
        FROM t_warehouse_feed_log
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND DATE(feed_date) = #{statDate} AND crop_id IS NOT NULL
        GROUP BY crop_id
        """)
    List<Map<String, Object>> selectCropFeedAgg(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /** 作物维度月台接收量（按 crop_id GROUP，veg_receive 自产 receive_type=1）。返 Map(cropId, receiveWeight)。 */
    @Select("""
        SELECT crop_id AS cropId, COALESCE(SUM(weight), 0) AS receiveWeight
        FROM t_warehouse_veg_receive
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND DATE(receive_time) = #{statDate} AND receive_type = 1 AND crop_id IS NOT NULL
        GROUP BY crop_id
        """)
    List<Map<String, Object>> selectCropReceiveAgg(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /**
     * 作物维度生产领用 / 退回（stock_flow 只有 plot_id 无 crop_id；经 t_warehouse_planting_record
     * 的 plot_id→crop_id 桥接到作物，crop_id 直接对 t_plant_crop_info.id）。返 Map(cropId, pickWeight, returnWeight)。
     * 同一茬的显式原料绑定优先；无显式绑定时沿用当日有效的种植记录规则。
     * 纯外购地块货不计（{@link #NOT_PURCHASE_ONLY_PLOT_GOODS}）。
     */
    @Select("""
        SELECT pr.crop_id AS cropId,
               COALESCE(SUM(CASE WHEN sf.flow_type = 'prod_pick_out' THEN sf.change_quantity ELSE 0 END), 0) AS pickWeight,
               COALESCE(SUM(CASE WHEN sf.flow_type = 'prod_return_in' THEN sf.change_quantity ELSE 0 END), 0) AS returnWeight
        FROM t_warehouse_stock_flow sf
        JOIN t_warehouse_planting_record pr ON pr.plot_id = sf.plot_id AND pr.del_flag = '0' AND pr.tenant_id = #{tenantId}
          AND pr.id = COALESCE((
        """ + EXPLICIT_CROP_SOURCE + """
          ), (SELECT p2.id FROM t_warehouse_planting_record p2
                        WHERE p2.plot_id = sf.plot_id AND p2.del_flag = '0' AND p2.tenant_id = #{tenantId}
                          AND p2.product_id IS NULL
                          AND (p2.plant_date IS NULL OR p2.plant_date <= #{statDate})
                          AND (p2.harvest_date IS NULL OR p2.harvest_date >= #{statDate})
                        ORDER BY p2.plant_date DESC, p2.id DESC LIMIT 1))
        WHERE sf.del_flag = '0' AND sf.tenant_id = #{tenantId}
          AND DATE(sf.flow_date) = #{statDate}
          AND sf.flow_type IN ('prod_pick_out', 'prod_return_in')
          AND sf.plot_id IS NOT NULL
        """ + NOT_PURCHASE_ONLY_PLOT_GOODS + """
        GROUP BY pr.crop_id
        """)
    List<Map<String, Object>> selectCropFlowAgg(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    /**
     * 作物维度损耗（loss_flow 按损耗类型用不同归集键 → crop_id）。返 Map(cropId, vegHandleLoss, productionLoss, manualLoss)。
     *
     * <p><b>归集键按 loss_type 分两路</b>：</p>
     * <ul>
     *   <li>毛菜损耗 veg_handle_loss：毛菜间产生、带 plot_id → 经 t_warehouse_planting_record
     *       的 plot_id→crop_id 桥接（取 statDate 当日有效的最近一条种植记录，避免轮作多记录行膨胀）。
     *       纯外购地块货不计（{@link #NOT_PURCHASE_ONLY_PLOT_GOODS}）。</li>
     *   <li>生产损耗 production_loss / 录入损耗 manual_loss：product 维度产生、plot_id 多为 NULL，
     *       经 product_id → 作物主产品反解到 crop_id（作物主产品 = lf.product_id）。
     *       原 plot 桥接会因 plot_id NULL 整条漏量，改 product 归集补全。</li>
     * </ul>
     * <p>两路按 crop_id UNION ALL 后外层再 GROUP，service 端按 crop 取三损耗值。</p>
     */
    @Select("""
        SELECT cropId,
               COALESCE(SUM(vegHandleLoss), 0) AS vegHandleLoss,
               COALESCE(SUM(productionLoss), 0) AS productionLoss,
               COALESCE(SUM(manualLoss), 0) AS manualLoss
        FROM (
          SELECT pr.crop_id AS cropId,
                 sf.loss_weight AS vegHandleLoss,
                 0 AS productionLoss,
                 0 AS manualLoss
          FROM t_warehouse_loss_flow sf
          JOIN t_warehouse_planting_record pr ON pr.plot_id = sf.plot_id AND pr.del_flag = '0' AND pr.tenant_id = #{tenantId}
            AND pr.id = COALESCE((
        """ + EXPLICIT_CROP_SOURCE + """
            ), (SELECT p2.id FROM t_warehouse_planting_record p2
                          WHERE p2.plot_id = sf.plot_id AND p2.del_flag = '0' AND p2.tenant_id = #{tenantId}
                            AND p2.product_id IS NULL
                            AND (p2.plant_date IS NULL OR p2.plant_date <= #{statDate})
                            AND (p2.harvest_date IS NULL OR p2.harvest_date >= #{statDate})
                          ORDER BY p2.plant_date DESC, p2.id DESC LIMIT 1))
          WHERE sf.del_flag = '0' AND sf.tenant_id = #{tenantId}
            AND DATE(sf.loss_date) = #{statDate}
            AND sf.loss_type = 'veg_handle_loss'
            AND sf.plot_id IS NOT NULL
        """ + NOT_PURCHASE_ONLY_PLOT_GOODS + """
          UNION ALL
          SELECT c.id AS cropId,
                 0 AS vegHandleLoss,
                 CASE WHEN lf.loss_type = 'production_loss' THEN lf.loss_weight ELSE 0 END AS productionLoss,
                 CASE WHEN lf.loss_type = 'manual_loss'     THEN lf.loss_weight ELSE 0 END AS manualLoss
          FROM t_warehouse_loss_flow lf
          JOIN t_plant_crop_info c ON c.del_flag = '0' AND c.tenant_id = #{tenantId}
           AND lf.product_id = (SELECT cp.product_id FROM t_plant_crop_product cp
                                  JOIN t_warehouse_product_info p
                                         ON p.id = cp.product_id AND p.del_flag = '0' AND p.tenant_id = #{tenantId}
                                 WHERE cp.crop_id = c.id AND cp.del_flag = '0' AND cp.tenant_id = #{tenantId}
                                 ORDER BY cp.id LIMIT 1)
          WHERE lf.del_flag = '0' AND lf.tenant_id = #{tenantId}
            AND DATE(lf.loss_date) = #{statDate}
            AND lf.loss_type IN ('production_loss', 'manual_loss')
            AND lf.product_id IS NOT NULL
        ) u
        GROUP BY cropId
        """)
    List<Map<String, Object>> selectCropLossAgg(@Param("tenantId") String tenantId, @Param("statDate") String statDate);

    @Select("""
        SELECT id FROM t_warehouse_product_info
        WHERE tenant_id = #{tenantId} AND del_flag = '0' AND belong_type = 'vegetable'
          AND product_attr = 2 AND LOWER(TRIM(product_unit)) IN ('kg', '公斤')
        """)
    List<Long> selectKgVegMaterialIds(@Param("tenantId") String tenantId);

    /** 账面余额；只有计件与商品单位一致且明确关联 kg 原料，才将材耗作为折重。 */
    @Select("""
        <script>
        SELECT locationId, stockUnit, SUM(balance) AS quantity,
               SUM(CASE WHEN kgPerUnit IS NOT NULL THEN balance * kgPerUnit ELSE 0 END) AS weight,
               SUM(CASE WHEN kgPerUnit IS NULL THEN balance ELSE 0 END) AS unconvertedCount
        FROM (
          SELECT s.location_id AS locationId, s.product_stock AS balance,
                 CASE WHEN LOWER(TRIM(s.product_unit)) IN ('kg', '公斤') THEN 'kg'
                      ELSE COALESCE(TRIM(s.product_unit), '') END AS stockUnit,
                 CASE WHEN LOWER(TRIM(s.product_unit)) IN ('kg', '公斤') THEN 1
                   <if test="!kgMaterialIds.isEmpty()">
                      WHEN LOWER(TRIM(s.product_unit)) = LOWER(TRIM(p.product_unit))
                        AND p.material_num > 0 AND p.product_material IN
                        <foreach collection="kgMaterialIds" item="id" open="(" separator="," close=")">#{id}</foreach>
                      THEN p.material_num
                   </if>
                 END AS kgPerUnit
          FROM t_warehouse_location_stock s
          LEFT JOIN t_warehouse_product_info p ON p.id = s.product_id AND p.tenant_id = s.tenant_id
            AND p.del_flag = '0' AND p.belong_type = 'vegetable' AND p.product_attr = 2
          WHERE s.tenant_id = #{tenantId} AND s.del_flag = '0' AND s.product_stock != 0
            AND (p.id IS NOT NULL OR (s.product_id IS NULL AND s.plot_id IS NOT NULL
                AND s.ear_no IS NULL AND s.medicine_id IS NULL AND s.white_bar_no IS NULL
                AND LOWER(TRIM(s.product_unit)) IN ('kg', '公斤')))
        ) stock
        GROUP BY locationId, stockUnit
        </script>
        """)
    List<VegStockBalance> selectCurrentVegStock(@Param("tenantId") String tenantId,
                                               @Param("kgMaterialIds") List<Long> kgMaterialIds);

    record VegStockBalance(long locationId, String stockUnit, BigDecimal quantity,
                           BigDecimal weight, BigDecimal unconvertedCount) {
    }

    @Delete("""
        DELETE FROM t_warehouse_veg_stock_snapshot
        WHERE tenant_id = #{tenantId} AND stat_date = #{today}
        """)
    int deleteVegStockSnapshot(@Param("tenantId") String tenantId, @Param("today") LocalDate today);

    @Insert("""
        INSERT INTO t_warehouse_veg_stock_snapshot
          (id, tenant_id, stat_date, location_id, stock_unit, stock_quantity, stock_weight,
           unconverted_count, create_time)
        VALUES (#{id}, #{tenantId}, #{today}, #{balance.locationId}, #{balance.stockUnit},
                #{balance.quantity}, #{balance.weight}, #{balance.unconvertedCount}, CURRENT_TIMESTAMP)
        """)
    int insertVegStockSnapshot(@Param("id") long id, @Param("tenantId") String tenantId,
                               @Param("today") LocalDate today, @Param("balance") VegStockBalance balance);

    /** 日、月末及当前年共用，按日期取最后一次已采集的整日余额。 */
    @Select("""
        SELECT stat_date, SUM(stock_weight) AS stockWeight, SUM(unconverted_count) AS unconvertedCount
        FROM t_warehouse_veg_stock_snapshot
        WHERE tenant_id = #{tenantId} AND del_flag = '0' AND stat_date BETWEEN #{from} AND #{to}
        GROUP BY stat_date
        ORDER BY stat_date DESC
        LIMIT 1
        """)
    VegStockTotals selectLatestVegStockTotals(@Param("tenantId") String tenantId,
                                             @Param("from") LocalDate from, @Param("to") LocalDate to);

    record VegStockTotals(LocalDate statDate, BigDecimal stockWeight, BigDecimal unconvertedCount) {
    }

    // ============================================================
    //  仓库月表（row18）源聚合 —— 从已落盘日表 Σ 回读
    // ============================================================

    /** 汇总日表。月白条出品率取截至昨日的可比日重量，矩阵和年度各取既定的日率基数。 */
    @Select("""
        SELECT COALESCE(SUM(slaughter_count), 0)              AS slaughterCount,
               COALESCE(SUM(slaughter_rate_arrive_weight), 0) AS sumRateArrive,
               COALESCE(SUM(slaughter_rate_base_weight), 0)   AS sumRateBase,
               COALESCE(SUM(cut_product_weight), 0)           AS sumCutProduct,
               COALESCE(SUM(cut_bar_weight), 0)              AS sumCutBar,
               COALESCE(SUM(bar_total_weight), 0)            AS sumBarWeight,
               COALESCE(SUM(bar_pig_count), 0)               AS sumBarPigCount,
               SUM(CASE WHEN stat_date < CURDATE() AND bar_yield_rate IS NOT NULL
                        THEN bar_yield_numer_weight END)     AS sumBarYieldNumerWeight,
               SUM(CASE WHEN stat_date < CURDATE() AND bar_yield_rate IS NOT NULL
                        THEN bar_yield_base_weight END)     AS sumBarYieldBaseWeight,
               COALESCE(SUM(CASE WHEN stat_date < CURDATE() AND bar_yield_rate > 0 THEN bar_yield_rate END), 0) AS sumDailyBarRate,
               COUNT(CASE WHEN stat_date < CURDATE() AND bar_yield_rate > 0 THEN 1 END) AS positiveBarRateDays,
               COALESCE(SUM(CASE WHEN slaughter_count > 0 THEN bar_yield_rate END), 0) AS barYieldRateSum,
               COUNT(CASE WHEN slaughter_count > 0 THEN bar_yield_rate END) AS barYieldRateDays,
               COALESCE(SUM(cut_bar_count), 0)               AS cutBarCount,
               COALESCE(SUM(cut_loss), 0)                    AS cutLoss,
               COALESCE(SUM(cut_bar_weight), 0)              AS cutLossPickupWeight,
               COALESCE(SUM(prod_pick_weight), 0)            AS vegProductionPickWeight,
               COALESCE(SUM(veg_raw_inbound_weight), 0)      AS vegRawInboundWeight,
               COALESCE(SUM(veg_delivery_out_weight), 0)     AS vegDeliveryOutWeight,
               COALESCE(SUM(veg_produced_portion_count), 0)   AS vegProducedPortionCount,
               COALESCE(AVG(CASE WHEN veg_demand_portion_count > 0 THEN veg_demand_fulfillment_rate END), 0) AS vegDemandRate,
               COALESCE(SUM(veg_demand_kg_excluded_count), 0)  AS vegDemandKgExcludedCount,
               COALESCE(SUM(veg_prod_return_weight), 0)      AS vegReturnWeight,
               COALESCE(SUM(veg_pack_usage_weight), 0)       AS vegPackUsageWeight,
               COALESCE(SUM(prod_loss_weight), 0)            AS vegProductionLossWeight,
               COALESCE(SUM(veg_damaged_portion_count), 0)   AS vegDamagedPortionCount,
               COALESCE(SUM(veg_standard_portion_count), 0)  AS vegStandardPortionCount,
               COALESCE(SUM(veg_overspec_portion_count), 0)  AS vegOverspecPortionCount,
               COALESCE(SUM(veg_overspec_percent_sum), 0)    AS vegOverspecPercentSum,
               COALESCE(SUM(veg_spec_qualified_count), 0)     AS vegSpecQualifiedCount,
               COALESCE(SUM(veg_undamaged_qualified_count), 0) AS vegUndamagedQualifiedCount
        FROM t_warehouse_indicator_record
        WHERE del_flag = '0' AND tenant_id = #{tenantId}
          AND DATE_FORMAT(stat_date, '%Y-%m') = #{month}
        """)
    Map<String, Object> sumMonthlyFromDaily(@Param("tenantId") String tenantId, @Param("month") String month);

    /** 汇总指定月份范围内的年度指标基数。 */
    @Select("""
        SELECT COALESCE(SUM(slaughter_count), 0) AS slaughterCount,
               COALESCE(SUM(bar_yield_rate_sum), 0) AS barYieldRateSum,
               COALESCE(SUM(bar_yield_rate_days), 0) AS barYieldRateDays,
               COALESCE(SUM(cut_bar_weight), 0) AS cutBarWeight,
               COALESCE(SUM(cut_product_weight), 0) AS cutProductWeight,
               COALESCE(SUM(cut_loss), 0) AS cutLoss,
               COALESCE(SUM(cut_loss_pickup_weight), 0) AS cutLossPickupWeight,
               COALESCE(SUM(veg_raw_inbound_weight), 0) AS vegRawInboundWeight,
               COALESCE(SUM(veg_delivery_out_weight), 0) AS vegDeliveryOutWeight,
               COALESCE(SUM(veg_damaged_portion_count), 0) AS vegDamagedPortionCount,
               COALESCE(SUM(veg_produced_portion_count), 0) AS vegProducedPortionCount,
               MAX(CASE WHEN stat_month = #{lastMonth} AND veg_end_stock_date = LAST_DAY(CONCAT(#{lastMonth}, '-01'))
                   THEN veg_end_stock_weight END) AS vegEndStockWeight
        FROM t_warehouse_monthly_record
        WHERE tenant_id = #{tenantId} AND del_flag = '0'
          AND stat_month >= #{firstMonth} AND stat_month <= #{lastMonth}
        """)
    Map<String, Object> sumAnnualFromMonthly(@Param("tenantId") String tenantId,
                                            @Param("firstMonth") String firstMonth,
                                            @Param("lastMonth") String lastMonth);
}
