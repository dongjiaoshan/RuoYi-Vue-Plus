SET NAMES utf8mb4;

INSERT INTO sys_dict_data
    (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type,
     css_class, list_class, is_default, create_by, create_time)
SELECT 1026017, '1001', 17, '移栽', 'transplanting', 'djs_farm_work_type', '', 'primary', 'N', 1, NOW()
WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data
    WHERE tenant_id = '1001' AND dict_type = 'djs_farm_work_type' AND dict_value = 'transplanting'
);

UPDATE t_plant_farm_records r
JOIN t_plant_plant_details d ON d.id = r.plant_detail_id AND d.tenant_id = r.tenant_id AND d.del_flag = '0'
JOIN t_plant_crop_info c ON c.id = d.crop_id AND c.tenant_id = d.tenant_id AND c.del_flag = '0'
JOIN t_plant_plot_info p ON p.id = d.plot_id AND p.tenant_id = d.tenant_id AND p.del_flag = '0'
JOIN t_plant_farm_records s ON s.plant_detail_id = d.id AND s.tenant_id = d.tenant_id
    AND s.farm_type = 'sowing' AND s.del_flag = '0'
SET r.farm_type = 'transplanting'
WHERE r.farm_type = 'planting' AND r.del_flag = '0'
  AND c.needs_transplant = 1 AND COALESCE(p.plot_type, '') <> 'nursery';
