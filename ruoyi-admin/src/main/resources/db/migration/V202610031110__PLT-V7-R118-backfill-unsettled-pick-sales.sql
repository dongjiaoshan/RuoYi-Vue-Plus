-- 切换时先停用旧活动录入和地块状态写入。临时表只在本次迁移会话可见。
SET @g3_cutover_at = NOW();
SET @g3_cutover_day = DATE(@g3_cutover_at);

START TRANSACTION;

CREATE TEMPORARY TABLE g3_pick_plot ENGINE=InnoDB AS
SELECT d.tenant_id, d.crop_id, d.id AS detail_id, d.plot_id,
       CASE WHEN d.begin_harvestdate >= '1000-01-01' THEN d.begin_harvestdate END AS begin_day,
       COALESCE(d.actual_yield, 0) AS before_yield,
       ROW_NUMBER() OVER (PARTITION BY d.tenant_id, d.crop_id ORDER BY d.id) AS rn,
       COUNT(*) OVER (PARTITION BY d.tenant_id, d.crop_id) AS plot_count
FROM t_plant_plant_details d
JOIN t_plant_plot_info p ON p.id = d.plot_id AND p.tenant_id = d.tenant_id
WHERE d.del_flag = '0' AND p.del_flag = '0' AND d.crop_id IS NOT NULL
  AND d.is_pick = 1 AND d.harvest_status = 'picking' AND d.plant_status = 'completed'
  AND d.rotated_at IS NULL AND p.plot_status IN (2, 3)
  AND COALESCE(p.plot_type, '') <> 'nursery';

CREATE TEMPORARY TABLE g3_pick_batch ENGINE=InnoDB AS
SELECT tenant_id, crop_id, COALESCE(MIN(begin_day), @g3_cutover_day) AS since_day
FROM g3_pick_plot
GROUP BY tenant_id, crop_id
HAVING COUNT(*) = COUNT(DISTINCT plot_id);

CREATE TEMPORARY TABLE g3_pick_sale ENGINE=InnoDB AS
SELECT a.id, a.tenant_id, a.crop_id, a.pick_weight AS kg
FROM t_plant_plant_activity a
JOIN g3_pick_batch b ON b.tenant_id = a.tenant_id AND b.crop_id = a.crop_id
WHERE a.del_flag = '0' AND a.pick_dest = 'sale' AND a.plot_id IS NULL
  AND COALESCE(a.settle_round, 0) = 0 AND a.pick_weight > 0
  AND a.create_time >= '1000-01-01' AND a.create_time < @g3_cutover_at
  AND a.activity_date >= b.since_day
  AND NOT EXISTS (SELECT 1 FROM t_plant_activity_allocation x
                   WHERE x.tenant_id = a.tenant_id AND x.activity_id = a.id AND x.del_flag = '0');

CREATE TEMPORARY TABLE g3_pick_total ENGINE=InnoDB AS
SELECT s.tenant_id, s.crop_id, SUM(s.kg) * 1000 AS grams,
       GREATEST(0,
           COALESCE((SELECT MAX(a.settle_round) FROM t_plant_plant_activity a
                     WHERE a.tenant_id = s.tenant_id AND a.crop_id = s.crop_id), 0),
           COALESCE((SELECT MAX(d.pick_settle_round) FROM t_plant_plant_details d
                     WHERE d.tenant_id = s.tenant_id AND d.crop_id = s.crop_id), 0)
       ) + 1 AS migration_round
FROM g3_pick_sale s
GROUP BY s.tenant_id, s.crop_id;

CREATE TEMPORARY TABLE g3_pick_delta ENGINE=InnoDB AS
SELECT q.tenant_id, q.crop_id, q.detail_id, q.before_yield, q.migration_round, q.grams,
       CASE WHEN q.rn = q.plot_count THEN q.grams - q.base_grams * (q.plot_count - 1)
            ELSE q.base_grams END * 0.001 AS kg
FROM (
    SELECT p.*, t.grams, t.migration_round, t.grams DIV p.plot_count AS base_grams
    FROM g3_pick_plot p JOIN g3_pick_total t USING (tenant_id, crop_id)
    WHERE t.migration_round <= 2147483647 AND t.grams <= p.plot_count * 1999999999998.0
) q;

-- 冲突、超限和守恒失败的批次整组跳过，源流水保留未结算标记以便人工核对。
CREATE TEMPORARY TABLE g3_pick_ready ENGINE=InnoDB AS
SELECT tenant_id, crop_id, MAX(migration_round) AS migration_round
FROM g3_pick_delta
GROUP BY tenant_id, crop_id
HAVING SUM(kg) * 1000 = MAX(grams)
   AND MAX(before_yield + kg) <= 999999999.999;

UPDATE t_plant_plant_details d
JOIN g3_pick_delta x ON x.detail_id = d.id AND x.tenant_id = d.tenant_id
JOIN g3_pick_ready r ON r.tenant_id = x.tenant_id AND r.crop_id = x.crop_id
SET d.actual_yield = COALESCE(d.actual_yield, 0) + x.kg
WHERE d.del_flag = '0' AND x.kg > 0;

UPDATE t_plant_plant_activity a
JOIN g3_pick_sale s ON s.id = a.id AND s.tenant_id = a.tenant_id
JOIN g3_pick_ready r ON r.tenant_id = s.tenant_id AND r.crop_id = s.crop_id
SET a.settle_round = r.migration_round
WHERE a.del_flag = '0' AND COALESCE(a.settle_round, 0) = 0;

COMMIT;

DROP TEMPORARY TABLE g3_pick_ready, g3_pick_delta, g3_pick_total, g3_pick_sale, g3_pick_batch, g3_pick_plot;
