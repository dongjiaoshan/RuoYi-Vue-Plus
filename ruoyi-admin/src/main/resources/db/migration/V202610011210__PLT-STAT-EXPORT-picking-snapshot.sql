ALTER TABLE t_plant_plot_status_daily
  ADD COLUMN is_picking TINYINT NOT NULL DEFAULT 0 COMMENT '是否有未退茬且处于采摘中的茬（可采摘）',
  ADD COLUMN picking_crop_ids JSON NULL COMMENT '采摘中品种 ID 的去重数组';
