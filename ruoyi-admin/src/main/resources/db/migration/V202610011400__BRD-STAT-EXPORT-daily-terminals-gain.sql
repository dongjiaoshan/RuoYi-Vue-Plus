-- D-0240：导出日表补仔猪死亡数、育肥猪死亡/淘汰数、日增重（与月表第 76、77、81、82 行同一计算，区间取当天）。
ALTER TABLE t_farm_indicator_record
  ADD COLUMN piglet_death_count INT NOT NULL DEFAULT 0 COMMENT '当日死亡仔猪数（按死亡时猪型归群，同月表第77行）',
  ADD COLUMN fattening_death_count INT NOT NULL DEFAULT 0 COMMENT '当日死亡育肥猪数（同月表第81行分子）',
  ADD COLUMN fattening_cull_count INT NOT NULL DEFAULT 0 COMMENT '当日淘汰育肥猪数（同月表第82行分子）',
  ADD COLUMN marketing_net_gain_kg DECIMAL(14,3) NOT NULL DEFAULT 0 COMMENT '当日出栏育肥猪（有断奶日期和断奶重）的出栏重−断奶重合计 kg',
  ADD COLUMN marketing_gain_days INT NOT NULL DEFAULT 0 COMMENT '同一批猪的出栏日−断奶日+1 合计',
  ADD COLUMN avg_daily_gain_grams DECIMAL(10,1) NULL DEFAULT NULL COMMENT '日增重 g/天 = 净增重×1000÷饲养天数；没有可算的猪为NULL';
