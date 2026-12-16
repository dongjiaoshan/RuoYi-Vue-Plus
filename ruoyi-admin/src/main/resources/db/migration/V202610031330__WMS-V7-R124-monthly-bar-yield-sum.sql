-- D-0252：从接收日的可比日报汇总白条重与同批猪只出栏重。
SET @h3_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 't_warehouse_monthly_record'
      AND column_name = 'bar_yield_numer_weight'
), 'DO 0', 'ALTER TABLE t_warehouse_monthly_record
    ADD COLUMN bar_yield_numer_weight DECIMAL(12,3) NULL COMMENT ''月白条出品率分子：可比日白条重之和（kg）''');
PREPARE h3_stmt FROM @h3_ddl;
EXECUTE h3_stmt;
DEALLOCATE PREPARE h3_stmt;

SET @h3_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 't_warehouse_monthly_record'
      AND column_name = 'bar_yield_base_weight'
), 'DO 0', 'ALTER TABLE t_warehouse_monthly_record
    ADD COLUMN bar_yield_base_weight DECIMAL(12,3) NULL COMMENT ''月白条出品率分母：可比日同批猪只出栏重之和（kg）''');
PREPARE h3_stmt FROM @h3_ddl;
EXECUTE h3_stmt;
DEALLOCATE PREPARE h3_stmt;

UPDATE t_warehouse_monthly_record m
LEFT JOIN (
    SELECT tenant_id, DATE_FORMAT(stat_date, '%Y-%m') AS stat_month,
           SUM(bar_yield_numer_weight) AS numer_weight,
           SUM(bar_yield_base_weight) AS base_weight
    FROM t_warehouse_indicator_record
    WHERE del_flag = '0' AND stat_date < CURDATE() AND bar_yield_rate IS NOT NULL
    GROUP BY tenant_id, DATE_FORMAT(stat_date, '%Y-%m')
) d ON d.tenant_id = m.tenant_id AND d.stat_month = m.stat_month
SET m.bar_yield_numer_weight = d.numer_weight,
    m.bar_yield_base_weight = d.base_weight,
    m.bar_yield_rate = CASE WHEN d.base_weight > 0
        THEN ROUND(CAST(d.numer_weight AS DECIMAL(24,12)) * 100 / d.base_weight, 2)
    END
WHERE m.del_flag = '0';
