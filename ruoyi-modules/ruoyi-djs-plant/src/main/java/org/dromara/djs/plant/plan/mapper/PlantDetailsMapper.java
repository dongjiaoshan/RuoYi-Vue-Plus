package org.dromara.djs.plant.plan.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.dromara.djs.plant.activity.service.IPlantActivityService.PickPlot;

import java.math.BigDecimal;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.plan.domain.vo.PlantCropTaskVo;
import org.dromara.djs.plant.plan.domain.vo.PlantDetailsVo;
import org.dromara.djs.plant.plan.domain.vo.PlantMonthTaskVo;
import org.dromara.djs.plant.plan.domain.vo.PlotYearPlanRowVo;
import org.dromara.djs.plant.plan.domain.vo.SeedSummaryVo;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 种植计划明细 Mapper（PLT-PLAN-001）。
 *
 * @author djs
 * @since PLT-PLAN-001
 */
public interface PlantDetailsMapper extends BaseMapperPlus<PlantDetails, PlantDetailsVo> {

    String PICK_PLOT_JOIN = """
          FROM t_plant_plant_details d
          JOIN t_plant_plot_info p ON p.id = d.plot_id AND p.tenant_id = d.tenant_id AND p.del_flag = '0'
        """;
    String PICK_PLOT_WHERE = """
         WHERE d.tenant_id = #{tenantId} AND d.del_flag = '0' AND d.crop_id IS NOT NULL
           AND d.is_pick = 1 AND d.plant_status = 'completed'
           AND d.rotated_at IS NULL AND p.plot_status IN (2, 3)
           AND COALESCE(p.plot_type, '') != 'nursery'
        """;

    String PICK_PLOT_FROM = PICK_PLOT_JOIN + PICK_PLOT_WHERE;
    String ACTIVE_PICK_PLOT_WHERE = PICK_PLOT_WHERE + " AND d.harvest_status = 'picking' AND d.activity_in_finished_at IS NULL ";
    String ACTIVE_PICK_PLOT_FROM = PICK_PLOT_JOIN + ACTIVE_PICK_PLOT_WHERE;
    // 历史数据可能未回填退茬时间；已被后续种植占用的完成茬次不重新出现在入库待处理列表。
    String CURRENT_FINISHED_ACTIVITY = """
        (d.harvest_status = 'completed' AND NOT EXISTS (
            SELECT 1 FROM t_plant_plant_details newer
             WHERE newer.tenant_id = d.tenant_id AND newer.del_flag = '0' AND newer.plot_id = d.plot_id
               AND newer.begin_actualdate > d.begin_actualdate
        ))
        """;
    String PENDING_ACTIVITY_IN_WHERE = PICK_PLOT_WHERE
        + " AND (d.harvest_status = 'picking' OR " + CURRENT_FINISHED_ACTIVITY + ")"
        + " AND d.activity_in_finished_at IS NULL ";

    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        SELECT d.id, d.crop_id, d.harvest_status, d.activity_in_finished_at
        """ + PICK_PLOT_FROM + " AND d.id = #{detailId} AND (d.harvest_status = 'picking' OR "
        + CURRENT_FINISHED_ACTIVITY + ") FOR UPDATE OF d")
    PlantDetails selectActivityIntakePlotForUpdate(@Param("tenantId") String tenantId, @Param("detailId") Long detailId);

    @InterceptorIgnore(tenantLine = "true")
    @Update("""
        UPDATE t_plant_plant_details
           SET activity_in_finished_at = NOW(), update_time = NOW(), update_by = #{userId}
         WHERE tenant_id = #{tenantId} AND id = #{detailId} AND del_flag = '0'
           AND is_pick = 1 AND harvest_status = 'completed' AND rotated_at IS NULL
           AND activity_in_finished_at IS NULL
        """)
    int finishActivityIntake(@Param("tenantId") String tenantId, @Param("detailId") Long detailId, @Param("userId") Long userId);

    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        <script>
        SELECT d.id AS detailId, d.plot_id AS plotId, p.plot_code AS plotCode
        """ + ACTIVE_PICK_PLOT_FROM + """
           AND d.crop_id = #{cropId}
         ORDER BY d.id ASC
         <if test="lock">FOR UPDATE</if>
        </script>
        """)
    List<PickPlot> selectActivePickPlots(@Param("tenantId") String tenantId, @Param("cropId") Long cropId,
                                         @Param("lock") boolean lock);

    /** 完采地块的采摘窗口须与本批仍在采摘的窗口相交，沿用活动切换时的批次起始口径。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        SELECT t.id
        """ + PICK_PLOT_JOIN + """
          LEFT JOIN t_plant_details_team dt ON dt.detail_id = d.id AND dt.tenant_id = d.tenant_id
                 AND dt.del_flag = '0' AND dt.role = 'harvest'
          JOIN t_plant_work_team t ON t.id = COALESCE(dt.team_id, d.harvest_by) AND t.tenant_id = d.tenant_id
                 AND t.del_flag = '0' AND t.team_status = 1
        """ + PICK_PLOT_WHERE + """
           AND d.crop_id = #{cropId}
           AND (d.harvest_status = 'picking' OR (
                d.harvest_status = 'completed'
                AND COALESCE(d.end_harvestdate, d.begin_harvestdate) >= COALESCE((
                    SELECT MIN(CASE WHEN d.begin_harvestdate >= '1000-01-01' THEN d.begin_harvestdate END)
        """ + ACTIVE_PICK_PLOT_FROM + """
                       AND d.crop_id = #{cropId}
                ), #{activityDate})
           ))
         ORDER BY d.id, t.id
         FOR UPDATE
        """)
    List<Long> selectPickBatchHarvestTeamsForUpdate(@Param("tenantId") String tenantId, @Param("cropId") Long cropId,
                                                   @Param("activityDate") LocalDate activityDate);

    @InterceptorIgnore(tenantLine = "true")
    @Update("""
        UPDATE t_plant_plant_details
           SET actual_yield = COALESCE(actual_yield, 0) + #{kg}, update_time = NOW(), update_by = #{userId}
         WHERE tenant_id = #{tenantId} AND id = #{detailId} AND del_flag = '0'
           AND COALESCE(actual_yield, 0) + #{kg} <= 999999999.999
        """)
    int addActivityYield(@Param("tenantId") String tenantId, @Param("detailId") Long detailId,
                         @Param("kg") BigDecimal kg, @Param("userId") Long userId);


    /**
     * 当月播种任务「明细级」列表（FIX-PLANT-SEED-001，mp 作物种植详情页逐块开工用）。
     *
     * <p>D2「拆两接口」的明细侧：一行一明细，保留 {@code id}（明细 id）+ {@code beginActualdate}，
     * 供详情页逐块开工（{@code startPlant({ detailIds:[p.id] })}）。首页作物卡 + 「全部(N)」计数
     * + 完成率走另一接口 {@link #selectCropTasks}（作物级聚合）。</p>
     *
     * <p>以当月种植明细为基，JOIN 地块（片区 / 面积）+ 作物（名 / 图）+ 计划（单号 / 自由文本日期），
     * 按片区 + 地块码排序。</p>
     *
     * <p>"当月" = {@code plant_month = #{month}}（明细表存 1-12 月份，非具体日期）。
     * 租户隔离：V1 单租户显式 {@code tenant_id='1001'}（未启全局 MP 拦截器，对齐
     * {@link PlantPlanMapper#selectDemandSummary}）。</p>
     *
     * @param month 当前月份 1-12
     * @return 当月播种任务明细行列表（无数据返空列表）
     */
    @Select("""
        SELECT
            d.id            AS id,
            d.plant_id      AS plantId,
            p.plan_no       AS planNo,
            d.plot_id       AS plotId,
            pl.plot_code    AS plotCode,
            pl.plot_name    AS plotName,
            pl.zone_id      AS zoneId,
            z.zone_name     AS zoneName,
            d.crop_id       AS cropId,
            c.crop_name     AS cropName,
            COALESCE(c.needs_transplant, 0) AS needsTransplant,
            pl.plot_type    AS plotType,
            COALESCE(NULLIF(SUBSTRING_INDEX(c.crop_image_url, ',', 1), ''), c.image_oss_id) AS cropImg,
            d.plot_area     AS area,
            d.plant_month   AS plantMonth,
            d.begin_actualdate AS beginActualdate,
            d.end_actualdate AS endActualdate,
            d.plant_period  AS plantPeriod,
            p.plant_date    AS planDate,
            -- row267：预计产量扣该地块该作物的灾害损失（钳零），与全站口径一致
            GREATEST(COALESCE(d.expected_yield, 0) - COALESCE(dl.disaster_loss, 0), 0) AS expectedYield,
            d.actual_yield  AS actualYield,
            d.plant_status  AS plantStatus
          FROM t_plant_plant_details d
          LEFT JOIN (SELECT fr.plot_id, fr.crop_id, SUM(fr.loss_yield) AS disaster_loss
                       FROM t_plant_farm_records fr
                      WHERE fr.del_flag = '0' AND fr.tenant_id = '1001'
                        AND fr.farm_type = 'disaster'
                        AND fr.plot_id IS NOT NULL AND fr.crop_id IS NOT NULL
                      GROUP BY fr.plot_id, fr.crop_id) dl
            ON dl.plot_id = d.plot_id AND dl.crop_id = d.crop_id
          JOIN t_plant_plant_plan p
            ON p.id = d.plant_id
           AND p.del_flag = '0'
           AND p.tenant_id = d.tenant_id
          LEFT JOIN t_plant_plot_info pl
            ON pl.id = d.plot_id
           AND pl.del_flag = '0'
          LEFT JOIN t_plant_plot_zone z
            ON z.id = pl.zone_id
           AND z.del_flag = '0'
          LEFT JOIN t_plant_crop_info c
            ON c.id = d.crop_id
           AND c.del_flag = '0'
         WHERE d.del_flag = '0'
           AND d.tenant_id = '1001'
           AND d.plant_month = #{month}
         ORDER BY z.zone_name ASC, pl.plot_code ASC, d.id ASC
        """)
    List<PlantMonthTaskVo> selectMonthTasks(@Param("month") Integer month);

    /**
     * 当月播种任务「作物级聚合」列表（FIX-PLT-MP-SEED-002，mp 播种首页作物卡）。
     *
     * <p>D2「拆两接口」的聚合侧：以当月明细按 {@code crop_id} GROUP BY，喂首页作物卡
     * + 「全部(N)」计数（= 作物数 = 返回行数）+ 完成率。逐块开工走 {@link #selectMonthTasks}。</p>
     *
     * <p>完成率口径（D1 = 开工进度）：{@code startedPlotCount / plotCount}，前端按两值算避免除零。
     * 一作物多地块时，{@code plotCount} = 明细行数（一明细一地块一行），
     * {@code startedPlotCount} = {@code begin_actualdate IS NOT NULL} 行数。</p>
     *
     * <p>展示字段取每组首行（按片区 + 地块码 + 明细 id 排序后 MIN/MAX 聚合）：作物图取该组任一非空图、
     * 片区名 {@code GROUP_CONCAT DISTINCT} 拼接、月份取 MIN、阶段/自由文本取该最早月份组内任一值。</p>
     *
     * <p>"当月" = {@code plant_month = #{month}}；租户隔离 V1 单租户显式 {@code tenant_id='1001'}。</p>
     *
     * @param month 当前月份 1-12
     * @return 当月播种作物聚合卡列表（无数据返空列表，行数 = 当月种植作物数）
     */
    @Select("""
        SELECT
            d.crop_id                       AS cropId,
            MAX(c.crop_name)                AS cropName,
            MAX(COALESCE(NULLIF(SUBSTRING_INDEX(c.crop_image_url, ',', 1), ''), c.image_oss_id)) AS cropImg,
            GROUP_CONCAT(DISTINCT z.zone_name ORDER BY z.zone_name SEPARATOR '、') AS zoneName,
            COALESCE(SUM(d.plot_area), 0)   AS totalArea,
            COUNT(*)                        AS plotCount,
            SUM(CASE WHEN d.begin_actualdate IS NOT NULL THEN 1 ELSE 0 END) AS startedPlotCount,
            MIN(d.plant_month)              AS plantMonth,
            MIN(d.plant_period)             AS plantPeriod,
            MAX(p.plant_date)               AS planDate
          FROM t_plant_plant_details d
          JOIN t_plant_plant_plan p
            ON p.id = d.plant_id
           AND p.del_flag = '0'
           AND p.tenant_id = d.tenant_id
          LEFT JOIN t_plant_plot_info pl
            ON pl.id = d.plot_id
           AND pl.del_flag = '0'
          LEFT JOIN t_plant_plot_zone z
            ON z.id = pl.zone_id
           AND z.del_flag = '0'
          LEFT JOIN t_plant_crop_info c
            ON c.id = d.crop_id
           AND c.del_flag = '0'
         WHERE d.del_flag = '0'
           AND d.tenant_id = '1001'
           AND d.plant_month = #{month}
         GROUP BY d.crop_id
         ORDER BY MAX(c.crop_name) ASC, d.crop_id ASC
        """)
    List<PlantCropTaskVo> selectCropTasks(@Param("month") Integer month);

    /** 月执行按实际完成月，达成率按本年本月计划与本月完成的交集。 */
    @Select("""
        SELECT
            COALESCE(ROUND(
                COUNT(CASE WHEN p.plan_year = #{year} AND d.plant_month = #{month}
                             AND d.plant_status = 'completed'
                             AND d.end_actualdate >= #{from} AND d.end_actualdate < #{until} THEN 1 END)
                / NULLIF(COUNT(CASE WHEN p.plan_year = #{year} AND d.plant_month = #{month} THEN 1 END), 0) * 100
            ), 0) AS monthCompletionRate,
            COUNT(DISTINCT CASE WHEN d.plant_status = 'completed'
                                  AND d.end_actualdate >= #{from} AND d.end_actualdate < #{until}
                                THEN d.crop_id END) AS todayCropKindCount,
            COUNT(CASE WHEN d.plant_status = 'completed'
                         AND d.end_actualdate >= #{from} AND d.end_actualdate < #{until}
                       THEN d.plot_id END) AS todayPlotCount
          FROM t_plant_plant_details d
          LEFT JOIN t_plant_plant_plan p ON p.id = d.plant_id AND p.tenant_id = #{tenantId} AND p.del_flag = '0'
         WHERE d.tenant_id = #{tenantId} AND d.del_flag = '0'
           AND ((p.plan_year = #{year} AND d.plant_month = #{month})
                OR (d.end_actualdate >= #{from} AND d.end_actualdate < #{until}))
        """)
    SeedSummaryVo selectSeedSummary(@Param("tenantId") String tenantId, @Param("year") int year,
                                    @Param("month") int month, @Param("from") LocalDate from,
                                    @Param("until") LocalDate until);

    /**
     * 向导 step3：批量统计某年份各地块的计划种植次数（轮作次数）（测试反馈 row27 子项1）。
     *
     * <p>"当年该地块计划种植次数" = 该地块在 planYear 下的种植明细行数
     * （JOIN 主表按 {@code p.plan_year=#{planYear}} 过滤）。一次 GROUP BY plot_id 批量返回，避免 N+1。
     * 仅统计入参 plotIds 内的地块；plotIds 为空时外层不调。</p>
     *
     * <p>租户隔离：V1 单租户显式 {@code tenant_id='1001'}，del_flag='0'。
     * 返回 Map 行：{@code plotId(Long) / rotationCount(Long)}，未命中的地块由 service 兜 0。</p>
     *
     * @param plotIds  本次返回的地块 id 列表
     * @param planYear 计划年份
     * @return 每行 plotId → rotationCount（无明细的地块不出现在结果里）
     */
    @Select("""
        <script>
        SELECT
            d.plot_id AS plotId,
            COUNT(*)  AS rotationCount
          FROM t_plant_plant_details d
          JOIN t_plant_plant_plan p
            ON p.id = d.plant_id
           AND p.del_flag = '0'
           AND p.tenant_id = d.tenant_id
           AND p.plan_year = #{planYear}
         WHERE d.del_flag = '0'
           AND d.tenant_id = '1001'
           AND d.plot_id IN
           <foreach collection="plotIds" item="pid" open="(" separator="," close=")">#{pid}</foreach>
         GROUP BY d.plot_id
        </script>
        """)
    List<Map<String, Object>> selectRotationCountByYear(@Param("plotIds") List<Long> plotIds,
                                                         @Param("planYear") Integer planYear);

    /**
     * 向导 step3「查看」弹框：某地块在某年份的计划实际数据列表（测试反馈 row27 子项2）。
     *
     * <p>列：计划种植时间（plant_month + plant_period）/ 计划种植作物（crop_name）/
     * 最早采摘日期 / 最晚采摘日期 / 种植状态 / 采摘状态。按月份 + 旬别升序。</p>
     *
     * <p>租户隔离：V1 单租户显式 {@code tenant_id='1001'}，del_flag='0'。</p>
     *
     * @param plotId   地块 id
     * @param planYear 计划年份
     * @return 该地块当年种植明细行列表（无数据返空列表）
     */
    @Select("""
        SELECT
            d.id                  AS detailId,
            d.plant_month         AS plantMonth,
            d.plant_period        AS plantPeriod,
            c.crop_name           AS cropName,
            d.earliest_harvestdate AS earliestHarvestdate,
            d.last_harvestdate    AS lastHarvestdate,
            d.plant_status        AS plantStatus,
            d.harvest_status      AS harvestStatus
          FROM t_plant_plant_details d
          JOIN t_plant_plant_plan p
            ON p.id = d.plant_id
           AND p.del_flag = '0'
           AND p.tenant_id = d.tenant_id
           AND p.plan_year = #{planYear}
          LEFT JOIN t_plant_crop_info c
            ON c.id = d.crop_id
           AND c.del_flag = '0'
         WHERE d.del_flag = '0'
           AND d.tenant_id = '1001'
           AND d.plot_id = #{plotId}
         ORDER BY d.plant_month ASC, d.plant_period ASC, d.id ASC
        """)
    List<PlotYearPlanRowVo> selectPlotYearPlanRows(@Param("plotId") Long plotId,
                                                   @Param("planYear") Integer planYear);
}
