SET NAMES utf8mb4;

INSERT IGNORE INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark
) VALUES
    (9323, '采摘活动入库管理', 9310, 5, 'pick-activity-in', 'djs-warehouse/inout/pickActivityIn/index', '',
     1, 1, 'C', '0', '0', 'djs:warehouse:inout:pickActivity:query', 'list', 1, NOW(), 'V7-R117'),
    (9324, '销售出库', 9323, 1, '', '', '',
     1, 1, 'F', '0', '0', 'djs:warehouse:inout:pickActivity:sale', '#', 1, NOW(), 'V7-R117');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT rm.role_id, CASE rm.menu_id WHEN 9317 THEN 9323 WHEN 9319 THEN 9324 END
FROM sys_role_menu rm
JOIN sys_role r ON r.role_id = rm.role_id AND r.del_flag = '0'
WHERE rm.menu_id IN (9317, 9319);
