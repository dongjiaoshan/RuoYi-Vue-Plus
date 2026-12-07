SET NAMES utf8mb4;

INSERT IGNORE INTO sys_dict_data
    (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type,
     css_class, list_class, is_default, create_by, create_time)
VALUES
    (1026013, '1001', 13, '播种',      'sowing',        'djs_farm_work_type', '', 'primary', 'N', 1, NOW()),
    (1026014, '1001', 14, '种植/移栽', 'planting',      'djs_farm_work_type', '', 'primary', 'N', 1, NOW()),
    (1026015, '1001', 15, '采摘开始',  'harvest_start', 'djs_farm_work_type', '', 'success', 'N', 1, NOW()),
    (1026016, '1001', 16, '采摘完成',  'harvest_end',   'djs_farm_work_type', '', 'success', 'N', 1, NOW());
