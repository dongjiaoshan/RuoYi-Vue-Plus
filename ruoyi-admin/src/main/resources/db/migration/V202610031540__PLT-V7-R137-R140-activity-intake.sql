-- 活动地块采摘完成与仓库入库收口分别记录；采摘中的普通地块允许单向转为活动。
ALTER TABLE t_plant_plant_details
    ADD COLUMN activity_in_finished_at DATETIME NULL COMMENT '采摘活动入库完成时间',
    ADD COLUMN activity_switched_at DATETIME NULL COMMENT '采摘中普通地块转为采摘活动时间',
    ADD COLUMN ordinary_yield_before_activity DECIMAL(12,3) NULL COMMENT '转活动前普通采摘累计重量';
