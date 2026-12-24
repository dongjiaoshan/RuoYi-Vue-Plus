-- V7 row147：每日收工时已完成采摘但尚未完成果蔬入库处理的地块数。
-- NULL 保留指标启用前的历史未知值，不能将旧快照误报为零。
ALTER TABLE t_plant_plot_snapshot_day
    ADD COLUMN harvest_processing_captured TINYINT NULL COMMENT '是否已采集入库未收口指标';
ALTER TABLE t_plant_plot_status_daily
    ADD COLUMN is_pending_harvest_processing TINYINT NULL COMMENT '是否存在采摘已完成但入库未收口的当茬';
ALTER TABLE t_plant_production_indicator_daily
    ADD COLUMN pending_harvest_processing_plot_count INT NULL COMMENT '收工时采摘已完成但入库未收口的地块数';
