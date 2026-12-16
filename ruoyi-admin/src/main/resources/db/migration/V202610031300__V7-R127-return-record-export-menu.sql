SET NAMES utf8mb4;

INSERT INTO sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark
)
SELECT 9159, '退回记录导出', 9158, 1, '#', '', '', 1, 0, 'F', '0', '0',
       'djs:warehouse:returnRecord:export', '#', 1, NOW(), 'V7-R127'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 9159);

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT rm.role_id, 9159
FROM sys_role_menu rm
JOIN sys_role r ON r.role_id = rm.role_id AND r.del_flag = '0'
WHERE rm.menu_id = 9158
  AND NOT EXISTS (
      SELECT 1 FROM sys_role_menu existing WHERE existing.role_id = rm.role_id AND existing.menu_id = 9159
  );
