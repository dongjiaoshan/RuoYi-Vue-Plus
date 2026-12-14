SET NAMES utf8mb4;

SET @return_record_order := (SELECT COALESCE(MAX(order_num), 0) + 1 FROM sys_menu WHERE parent_id = 9302);

INSERT IGNORE INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark
) VALUES
    (9158, '退回记录', 9302, @return_record_order, 'returnRecord', 'djs-warehouse/returnRecord/index', '',
     1, 0, 'C', '0', '0', 'djs:warehouse:returnRecord:list', 'list', 1, NOW(), 'V7-R111');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT rm.role_id, 9158
FROM sys_role_menu rm
JOIN sys_role r ON r.role_id = rm.role_id AND r.del_flag = '0'
LEFT JOIN sys_role_menu warehouse ON warehouse.role_id = rm.role_id AND warehouse.menu_id = 9000
LEFT JOIN sys_role_menu inventory ON inventory.role_id = rm.role_id AND inventory.menu_id = 9302
WHERE rm.menu_id = 9210
  AND (rm.role_id = 1 OR (warehouse.role_id IS NOT NULL AND inventory.role_id IS NOT NULL));
