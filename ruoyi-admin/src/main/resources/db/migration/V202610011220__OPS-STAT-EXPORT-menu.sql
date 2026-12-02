SET NAMES utf8mb4;

INSERT IGNORE INTO sys_menu (
    menu_id, menu_name, parent_id, order_num,
    path, component, query_param,
    is_frame, is_cache, menu_type, visible, status,
    perms, icon, create_by, create_time, remark)
VALUES
    (12050, '生产指标导出', 12000, 2, 'statExport', 'djs-ops/statExport/index', '',
     1, 0, 'C', '0', '0',
     'djs:stat:export:export', 'download', 1, NOW(), 'D-0234 养殖/种植/仓库/门店生产指标按日月年导出 Excel，供业务员用 AI 做看板'),
    (12051, '导出', 12050, 1, '', '', '',
     1, 0, 'F', '0', '0',
     'djs:stat:export:export', '#', 1, NOW(), 'D-0234 GET /djs/stat/export/domains、POST /djs/stat/export');

-- D-0236：默认开给超级管理员、系统管理员、老板、管理人员；业务员由甲方管理员在角色管理里分配。
INSERT IGNORE INTO sys_role_menu (role_id, menu_id) VALUES
    (1, 12050), (1, 12051),
    (101, 12050), (101, 12051),
    (102, 12050), (102, 12051),
    (103, 12050), (103, 12051);
