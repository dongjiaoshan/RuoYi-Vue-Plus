INSERT IGNORE INTO t_md_biz_code_rule
    (tenant_id, code_type, pattern, daily_reset, prefix, seq_length, status, create_by, create_time)
VALUES ('1001', 'FARM_RECORD_NO', 'FR{yyyyMMdd}{seq4}', 1, 'FR', 4, '0', 1, NOW());

-- 已删的记录号也算用过。以编码日期前缀为准，补录的农事日期可与之不同。
INSERT INTO t_md_biz_code_sequence
    (tenant_id, code_type, seq_date, current_seq, create_by, create_time)
SELECT '1001', 'FARM_RECORD_NO', seed.seq_date, seed.max_seq, 1, NOW()
FROM (
    SELECT SUBSTRING(record_no, 3, 8) AS seq_date,
           MAX(CAST(SUBSTRING(record_no, 11) AS UNSIGNED)) AS max_seq
    FROM t_plant_farm_records
    WHERE tenant_id = '1001'
      AND REGEXP_LIKE(record_no, '^FR[0-9]{12,}$', 'i')
      AND SUBSTRING(record_no, 3, 8) >= DATE_FORMAT(CURRENT_DATE, '%Y%m%d')
    GROUP BY SUBSTRING(record_no, 3, 8)
) seed
ON DUPLICATE KEY UPDATE current_seq = GREATEST(t_md_biz_code_sequence.current_seq, seed.max_seq);
