package org.dromara.djs.plant.pick.mapper;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Param;
import org.dromara.djs.plant.pick.domain.vo.PickActivityDetailVo;
import org.apache.ibatis.annotations.Select;
import org.dromara.djs.plant.pick.domain.vo.PickActivityVo;

import java.time.LocalDate;
import java.util.List;

/**
 * 采摘活动只读聚合报表 Mapper。
 *
 * <p>对 {@code t_plant_plant_details} 按「作物 + 活动(采摘)日期」聚合，
 * 逐行一条「某作物某天」的采摘汇总。仅查询，无写操作。</p>
 *
 * @author djs
 */
public interface PickActivityMapper {

    /**
     * 每日采摘聚合报表（GROUP BY crop_id, end_harvestdate）。
     *
     * <p>每行字段：</p>
     * <ul>
     *   <li>{@code plotCount} = 当日 COUNT(DISTINCT plot_id)</li>
     *   <li>{@code todayPickWeight} = 当日 SUM(actual_yield)</li>
     *   <li>{@code expectedYield} = 当日 SUM(expected_yield)</li>
     *   <li>{@code cumulativePickWeight} = 同作物截至该日累计 SUM(actual_yield)（窗口函数）</li>
     * </ul>
     *
     * <p>口径：{@code end_harvestdate IS NOT NULL}（已采摘完成才计入活动日期）、
     * {@code del_flag='0'}、租户过滤。</p>
     *
     * @param tenantId  租户编号
     * @param cropName  可选：作物名称模糊过滤
     * @param beginDate 可选：活动日期范围起（含）
     * @param endDate   可选：活动日期范围止（含）
     * @return 聚合行列表（按活动日期 DESC、作物 id ASC 排序）
     */
    @Select("""
        <script>
        SELECT
            t.crop_id        AS cropId,
            c.crop_name      AS cropName,
            t.activity_date  AS activityDate,
            COALESCE(p.plot_count, 0)     AS plotCount,
            t.today_pick_weight           AS todayPickWeight,
            COALESCE(p.expected_yield, 0) AS expectedYield,
            SUM(t.today_pick_weight) OVER (
                PARTITION BY t.crop_id ORDER BY t.activity_date
                ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
            ) AS cumulativePickWeight,
            t.sale_weight      AS saleWeight,
            t.veg_fresh_weight AS vegFreshWeight
          FROM (
            -- DENGBO-R4：以采摘活动 t_plant_plant_activity 按 (crop_id, activity_date) 为驱动行，
            -- 今日采摘重量含历史全部去向，销售及毛菜单列展示。
            -- 销售口径 = 显式 sale + 历史 NULL 去向（旧采摘录入无去向，视作销售）。
            SELECT
                pa.crop_id       AS crop_id,
                pa.activity_date AS activity_date,
                SUM(COALESCE(pa.pick_weight, pa.daily_weight)) AS today_pick_weight,
                COALESCE(SUM(CASE WHEN pa.pick_dest = 'sale' OR pa.pick_dest IS NULL THEN COALESCE(pa.pick_weight, pa.daily_weight) ELSE 0 END), 0) AS sale_weight,
                COALESCE(SUM(CASE WHEN pa.pick_dest = 'veg_fresh' THEN COALESCE(pa.pick_weight, pa.daily_weight) ELSE 0 END), 0) AS veg_fresh_weight
              FROM t_plant_plant_activity pa
             WHERE pa.del_flag = '0'
               AND pa.tenant_id = #{tenantId}
             GROUP BY pa.crop_id, pa.activity_date
          ) t
          LEFT JOIN t_plant_crop_info c ON c.id = t.crop_id AND c.del_flag = '0'
          LEFT JOIN (
            -- 作物级（非按日）：活动地块数 + 预计总产量（取该作物全部地块，逐日行复用）
            -- row267：预计产量扣灾害损失。**逐地块**先扣再钳零、最后才求和 ——
            -- 先 SUM 后扣的话，某地块损失超过它自己的理论产量时会吃掉别的地块产量。
            SELECT d.crop_id AS crop_id,
                   COUNT(DISTINCT d.plot_id) AS plot_count,
                   COALESCE(SUM(GREATEST(COALESCE(d.expected_yield, 0) - COALESCE(dl.disaster_loss, 0), 0)), 0) AS expected_yield
              FROM t_plant_plant_details d
              LEFT JOIN (SELECT fr.plot_id, fr.crop_id, SUM(fr.loss_yield) AS disaster_loss
                           FROM t_plant_farm_records fr
                          WHERE fr.del_flag = '0' AND fr.tenant_id = #{tenantId}
                            AND fr.farm_type = 'disaster'
                            AND fr.plot_id IS NOT NULL AND fr.crop_id IS NOT NULL
                          GROUP BY fr.plot_id, fr.crop_id) dl
                ON dl.plot_id = d.plot_id AND dl.crop_id = d.crop_id
             WHERE d.del_flag = '0' AND d.tenant_id = #{tenantId}
             GROUP BY d.crop_id
          ) p ON p.crop_id = t.crop_id
         <where>
            <if test='cropName != null and cropName != ""'> AND c.crop_name LIKE CONCAT('%', #{cropName}, '%') </if>
            <if test='beginDate != null'>        AND t.activity_date &gt;= #{beginDate}  </if>
            <if test='endDate != null'>          AND t.activity_date &lt;= #{endDate}    </if>
         </where>
         ORDER BY t.activity_date DESC, t.crop_id ASC
        </script>
        """)
    List<PickActivityVo> selectDailyReport(
        @Param("tenantId") String tenantId,
        @Param("cropName") String cropName,
        @Param("beginDate") LocalDate beginDate,
        @Param("endDate") LocalDate endDate);

    @Select("""
        SELECT /*+ SET_VAR(group_concat_max_len = 1048576) */ a.id,
               DATE_FORMAT(a.create_time, '%Y-%m-%d %H:%i:%s') AS recordTime,
               COALESCE(a.pick_weight, a.daily_weight) AS pickWeight,
               COALESCE(a.pick_dest, 'sale') AS pickDest,
               CASE WHEN a.pick_dest = 'veg_fresh' THEN '毛菜入库' ELSE '销售' END AS pickDestName,
               CASE WHEN a.pick_dest = 'veg_fresh' THEN p.plot_code ELSE (
                    SELECT GROUP_CONCAT(x.plot_code ORDER BY x.plant_detail_id SEPARATOR '、')
                      FROM t_plant_activity_allocation x
                     WHERE x.tenant_id = a.tenant_id AND x.activity_id = a.id AND x.del_flag = '0'
               ) END AS plotCodes,
               COALESCE(
                 (SELECT GROUP_CONCAT(DISTINCT wt.team_name ORDER BY wt.team_name SEPARATOR '、')
                    FROM t_plant_activity_team at
                    JOIN t_plant_work_team wt
                      ON wt.id = at.team_id AND wt.tenant_id = at.tenant_id AND wt.del_flag = '0'
                   WHERE at.tenant_id = a.tenant_id AND at.activity_id = a.id AND at.del_flag = '0'),
                 historical.team_name
               ) AS teamNames,
               a.perf_percent AS perfPercent,
               COALESCE(CONCAT(a.perf_percent, '%'), '—') AS perfPercentText
          FROM t_plant_plant_activity a
          LEFT JOIN t_plant_plot_info p
            ON p.tenant_id = a.tenant_id AND p.id = a.plot_id AND p.del_flag = '0'
          LEFT JOIN t_plant_work_team historical
            ON historical.tenant_id = a.tenant_id AND historical.id = a.activity_by AND historical.del_flag = '0'
         WHERE a.tenant_id = #{tenantId} AND a.del_flag = '0'
           AND a.crop_id = #{cropId} AND a.activity_date = #{activityDate}
           AND (a.pick_dest IS NULL OR a.pick_dest IN ('sale', 'veg_fresh'))
         ORDER BY a.create_time DESC, a.id DESC
        """)
    List<PickActivityDetailVo> selectDetails(IPage<PickActivityDetailVo> page,
                                             @Param("tenantId") String tenantId, @Param("cropId") Long cropId,
                                             @Param("activityDate") LocalDate activityDate);
}
