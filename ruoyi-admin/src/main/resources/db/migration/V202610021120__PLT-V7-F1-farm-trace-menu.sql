SET NAMES utf8mb4;
START TRANSACTION;

UPDATE sys_menu SET order_num = 3
WHERE menu_id = 8100 AND parent_id = 8007 AND order_num = 2;

INSERT IGNORE INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param,
     is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time)
VALUES
    (8310, '农事追溯', 8007, 2, 'trace', 'djs-plant/work/trace/index', '',
     1, 0, 'C', '0', '0', 'djs:plant:farmTrace:*', 'documentation', 1, NOW());

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT role_id, 8310 FROM sys_role_menu WHERE menu_id = 8098;

COMMIT;
