SET NAMES utf8mb4;

SET @pig_trace_order := (SELECT COALESCE(MAX(order_num), 0) + 1 FROM sys_menu WHERE parent_id = 9302);

INSERT IGNORE INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark
) VALUES
    (9333, '猪只全流程追溯', 9302, @pig_trace_order, 'pigTrace', 'djs-warehouse/pigTrace/index', '',
     1, 0, 'C', '0', '0', 'djs:warehouse:pigTrace:list', 'list', 1, NOW(), 'V7-R110'),
    (9334, '猪只追溯明细查询', 9333, 1, '', '', '', 1, 0, 'F', '0', '0',
     'djs:warehouse:pigTrace:query', '#', 1, NOW(), 'V7-R110'),
    (9335, '猪只追溯明细导出', 9333, 2, '', '', '', 1, 0, 'F', '0', '0',
     'djs:warehouse:pigTrace:export', '#', 1, NOW(), 'V7-R110');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT rm.role_id, rm.menu_id + 3
FROM sys_role_menu rm
JOIN sys_role r ON r.role_id = rm.role_id AND r.del_flag = '0'
LEFT JOIN sys_role_menu warehouse ON warehouse.role_id = rm.role_id AND warehouse.menu_id = 9000
LEFT JOIN sys_role_menu inventory ON inventory.role_id = rm.role_id AND inventory.menu_id = 9302
WHERE rm.menu_id IN (9330, 9331, 9332)
  AND (rm.role_id = 1 OR (warehouse.role_id IS NOT NULL AND inventory.role_id IS NOT NULL));
