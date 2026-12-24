SET NAMES utf8mb4;

INSERT INTO sys_dict_data
    (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type,
     css_class, list_class, is_default, create_by, create_time)
SELECT 1026017, '1001', 17, '移栽', 'transplanting', 'djs_farm_work_type', '', 'primary', 'N', 1, NOW()
WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data
    WHERE tenant_id = '1001' AND dict_type = 'djs_farm_work_type' AND dict_value = 'transplanting'
);
