UPDATE sys_menu
SET menu_name = '采摘活动销售管理', update_time = NOW()
WHERE menu_id = 9323 AND perms = 'djs:warehouse:inout:pickActivity:query';

UPDATE sys_menu
SET menu_name = '销售', update_time = NOW()
WHERE menu_id = 9324 AND perms = 'djs:warehouse:inout:pickActivity:sale';
