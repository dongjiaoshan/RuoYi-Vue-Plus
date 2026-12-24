UPDATE t_plant_farm_records
   SET farm_type = CASE BINARY remark
       WHEN '采摘状态调整为采摘中' THEN 'harvest_start'
       WHEN '采摘状态调整为采摘完成' THEN 'harvest_end'
       END,
       remark = NULL,
       update_time = NOW()
 WHERE farm_type = 'harvest_activity'
   AND BINARY remark IN ('采摘状态调整为采摘中', '采摘状态调整为采摘完成');
