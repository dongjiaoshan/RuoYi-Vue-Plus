DROP TEMPORARY TABLE IF EXISTS f1_harvest, f1_planting;
START TRANSACTION;

-- 重跑时保留已选记录参与排序，避免重复记录被选为同一明细的采收起点或终点。
CREATE TEMPORARY TABLE f1_harvest AS
WITH candidates AS (
    SELECT d.id AS detail_id, d.begin_harvestdate, d.end_harvestdate,
           d.harvest_status, r.id AS record_id, r.farm_date
    FROM t_plant_plant_details d
    JOIN t_plant_farm_records r
      ON BINARY r.tenant_id = BINARY d.tenant_id
     AND r.plot_id = d.plot_id AND r.crop_id = d.crop_id AND r.plant_id = d.plant_id
     AND r.del_flag = '0' AND r.farm_type IN ('harvest', 'harvest_start', 'harvest_end')
     AND (r.farm_date = d.begin_harvestdate
          OR (d.harvest_status = 'completed' AND r.farm_date = d.end_harvestdate))
    WHERE d.del_flag = '0' AND d.begin_harvestdate IS NOT NULL
      AND COALESCE(d.is_pick, 2) <> 1
), starts AS (
    SELECT detail_id, MIN(record_id) AS record_id
    FROM candidates
    WHERE farm_date = begin_harvestdate
    GROUP BY detail_id
), choices AS (
    SELECT detail_id, record_id, 'harvest_start' AS farm_type FROM starts
    UNION ALL
    SELECT c.detail_id, MAX(c.record_id), 'harvest_end'
    FROM candidates c LEFT JOIN starts s ON s.detail_id = c.detail_id
    WHERE c.harvest_status = 'completed' AND c.farm_date = c.end_harvestdate
      AND (s.record_id IS NULL OR c.record_id <> s.record_id)
    GROUP BY c.detail_id
)
SELECT record_id, MAX(detail_id) AS detail_id, MAX(farm_type) AS farm_type
FROM choices
GROUP BY record_id
HAVING COUNT(*) = 1;

UPDATE t_plant_farm_records r JOIN f1_harvest h ON h.record_id = r.id
SET r.farm_type = h.farm_type, r.plant_detail_id = h.detail_id
WHERE r.del_flag = '0' AND r.farm_type = 'harvest';

CREATE TEMPORARY TABLE f1_planting AS
WITH eligible AS (
    SELECT d.id AS detail_id, d.tenant_id, d.plant_id, d.plot_id, d.crop_id,
           d.begin_actualdate, d.plant_by, COALESCE(d.transplant_adjusted, 0) AS adjusted
    FROM t_plant_plant_details d
    WHERE d.del_flag = '0' AND d.plant_status = 'completed'
      AND d.begin_actualdate >= '1000-01-01' AND d.plot_id IS NOT NULL
      AND NOT EXISTS (
          SELECT 1 FROM t_plant_farm_records r
          WHERE r.plant_detail_id = d.id AND BINARY r.tenant_id = BINARY d.tenant_id
            AND r.farm_type = 'planting' AND r.del_flag = '0'
      )
), transplant_sources AS (
    SELECT d.detail_id, r.id AS source_record_id, r.farm_date, r.farm_by,
           ROW_NUMBER() OVER (PARTITION BY d.detail_id ORDER BY r.farm_date, r.id) AS rn
    FROM eligible d
    JOIN t_plant_farm_records r
      ON BINARY r.tenant_id = BINARY d.tenant_id
     AND r.plant_id = d.plant_id AND r.crop_id = d.crop_id AND r.transplant_plot = d.plot_id
     AND r.plot_id <> d.plot_id AND r.farm_type = 'transplant' AND r.del_flag = '0'
     AND r.farm_date >= '1000-01-01'
    WHERE d.adjusted = 1 AND EXISTS (
        SELECT 1
        FROM t_plant_plant_details s
        JOIN t_plant_plot_info p ON p.id = s.plot_id AND BINARY p.tenant_id = BINARY s.tenant_id
        WHERE BINARY s.tenant_id = BINARY d.tenant_id
          AND s.plant_id = d.plant_id AND s.crop_id = d.crop_id AND s.plot_id = r.plot_id
          AND s.del_flag = '0' AND p.plot_type = 'nursery'
    )
), planting_rows AS (
    SELECT d.detail_id, d.tenant_id, d.plant_id, d.plot_id, d.crop_id,
           COALESCE(p.plot_status, 2) AS plot_type, LEFT(c.crop_name, 64) AS crop_name,
           COALESCE(t.farm_date, d.begin_actualdate) AS farm_date, t.source_record_id,
           CASE WHEN t.source_record_id IS NULL
                THEN COALESCE(
                    (SELECT dt.team_id FROM t_plant_details_team dt
                     WHERE dt.detail_id = d.detail_id AND BINARY dt.tenant_id = BINARY d.tenant_id
                       AND dt.role = 'plant' AND dt.del_flag = '0'
                     ORDER BY dt.id LIMIT 1), d.plant_by)
                ELSE COALESCE(
                    (SELECT ft.team_id FROM t_farm_records_team ft
                     WHERE ft.record_id = t.source_record_id AND BINARY ft.tenant_id = BINARY d.tenant_id
                       AND ft.del_flag = '0'
                     ORDER BY ft.id LIMIT 1), t.farm_by)
           END AS farm_by
    FROM eligible d
    LEFT JOIN transplant_sources t ON t.detail_id = d.detail_id AND t.rn = 1
    LEFT JOIN t_plant_plot_info p ON p.id = d.plot_id AND BINARY p.tenant_id = BINARY d.tenant_id
    LEFT JOIN t_plant_crop_info c ON c.id = d.crop_id AND BINARY c.tenant_id = BINARY d.tenant_id
    WHERE d.adjusted <> 1 OR t.source_record_id IS NOT NULL
), existing_sequences AS (
    SELECT tenant_id, LEFT(record_no, 10) AS prefix, MAX(CAST(RIGHT(record_no, 4) AS UNSIGNED)) AS seq
    FROM t_plant_farm_records
    WHERE CHAR_LENGTH(record_no) = 14 AND REGEXP_LIKE(record_no, '^FR[0-9]{12}$')
    GROUP BY tenant_id, LEFT(record_no, 10)
), numbered AS (
    SELECT p.*,
           GREATEST(COALESCE((SELECT MAX(r.id) FROM t_plant_farm_records r), 0), 0)
               + ROW_NUMBER() OVER (ORDER BY p.detail_id) AS id,
           COALESCE(s.seq, 0)
               + ROW_NUMBER() OVER (PARTITION BY p.tenant_id, p.farm_date ORDER BY p.detail_id) AS seq
    FROM planting_rows p
    LEFT JOIN existing_sequences s ON BINARY s.tenant_id = BINARY p.tenant_id
        AND BINARY UPPER(s.prefix) = BINARY CONCAT('FR', DATE_FORMAT(p.farm_date, '%Y%m%d'))
)
SELECT n.*, CONCAT('FR', DATE_FORMAT(n.farm_date, '%Y%m%d'), LPAD(n.seq, 4, '0')) AS record_no
FROM numbered n
WHERE n.seq <= 9999 AND n.id <= 9223372036854775807;

INSERT INTO t_plant_farm_records
    (id, tenant_id, record_no, plant_id, plot_id, plot_type, crop_id, crop_name,
     farm_type, farm_date, farm_by, plant_detail_id, create_time)
SELECT id, tenant_id, record_no, plant_id, plot_id, plot_type, crop_id, crop_name,
       'planting', farm_date, farm_by, detail_id, NOW()
FROM f1_planting;

-- 复制已选的全部班组。旧记录没有班组关联时，沿用原单列保存的主班组。
INSERT IGNORE INTO t_farm_records_team (tenant_id, record_id, team_id, create_time)
SELECT p.tenant_id, p.id, dt.team_id, NOW()
FROM f1_planting p
JOIN t_plant_details_team dt ON dt.detail_id = p.detail_id AND BINARY dt.tenant_id = BINARY p.tenant_id
WHERE p.source_record_id IS NULL AND dt.role = 'plant' AND dt.del_flag = '0';

INSERT IGNORE INTO t_farm_records_team (tenant_id, record_id, team_id, create_time)
SELECT p.tenant_id, p.id, ft.team_id, NOW()
FROM f1_planting p
JOIN t_farm_records_team ft ON ft.record_id = p.source_record_id AND BINARY ft.tenant_id = BINARY p.tenant_id
WHERE ft.del_flag = '0';

INSERT IGNORE INTO t_farm_records_team (tenant_id, record_id, team_id, create_time)
SELECT tenant_id, id, farm_by, NOW() FROM f1_planting WHERE farm_by IS NOT NULL;

DROP TEMPORARY TABLE f1_harvest, f1_planting;
COMMIT;
