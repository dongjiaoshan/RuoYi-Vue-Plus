UPDATE sys_dict_data
   SET dict_label = '病虫害防治', update_time = NOW()
 WHERE dict_type = 'djs_farm_work_type' AND dict_value = 'pest_control';
