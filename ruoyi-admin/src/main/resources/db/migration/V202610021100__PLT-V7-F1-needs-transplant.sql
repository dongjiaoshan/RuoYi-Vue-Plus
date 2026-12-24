ALTER TABLE t_plant_crop_info
    ADD COLUMN needs_transplant TINYINT NOT NULL DEFAULT 0 COMMENT '是否需要移栽 1=是 0=否';
