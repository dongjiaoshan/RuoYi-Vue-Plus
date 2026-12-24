package org.dromara.djs.breed.dashboard.export;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.breed.core.service.IAgeBucketingService;
import org.dromara.djs.breed.dashboard.mapper.AggregateQueryMapper;
import org.dromara.djs.breed.dashboard.mapper.StockStructureMapper;
import org.dromara.djs.breed.dashboard.service.IDashboardService;
import org.dromara.djs.common.export.ExportGranularity;
import org.dromara.djs.common.export.IndicatorExportQuery;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

@Tag("dev")
@EnabledIfEnvironmentVariable(named = "DJS_STAT_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:3316/.*")
class BreedIndicatorExportMysqlTest {

    @Test
    void countsFatteningPigsAtMonthEndAndByWeekFromEachDaysSnapshot() throws Exception {
        LocalDate day = LocalDate.of(2026, 7, 20);
        try (var connection = DriverManager.getConnection(System.getenv("DJS_STAT_MYSQL_URL"),
                 System.getenv("DJS_STAT_MYSQL_USER"), System.getenv("DJS_STAT_MYSQL_PASSWORD"));
             var statement = connection.createStatement()) {
            statement.execute("""
                CREATE TEMPORARY TABLE t_farm_pig_snapshot
                    (tenant_id VARCHAR(20), snap_date DATE, pig_id BIGINT, pig_type VARCHAR(20),
                     current_status VARCHAR(20), birth_date DATE)
                """);
            statement.execute("""
                CREATE TEMPORARY TABLE t_farm_stock_structure_daily
                    (tenant_id VARCHAR(20), stat_date DATE, dimension VARCHAR(20), bucket VARCHAR(20),
                     head_count INT, del_flag CHAR(1))
                """);
            // 7/27 日龄分别为 373、366、365、362、359、352、345；7/31 的第 4、5 头分别为 366、363。
            statement.execute("""
                INSERT INTO t_farm_pig_snapshot VALUES
                    ('1001','2026-07-20',1,'fattening','','2025-07-19'),
                    ('1001','2026-07-20',2,'fattening','','2025-07-26'),
                    ('1001','2026-07-20',3,'fattening','','2025-07-27'),
                    ('1001','2026-07-20',4,'fattening','','2025-07-30'),
                    ('1001','2026-07-20',5,'fattening','','2025-08-02'),
                    ('1001','2026-07-20',6,'fattening','','2025-08-09'),
                    ('1001','2026-07-20',7,'fattening','','2025-08-16'),
                    ('1001','2026-07-20',8,'fattening','END','2025-01-01'),
                    ('1001','2026-07-20',9,'piglet','','2025-01-01'),
                    ('1001','2026-07-20',10,'fattening','',NULL),
                    ('2001','2026-07-20',11,'fattening','','2025-01-01'),
                    ('1001','2026-07-21',12,'sow','PZ','2025-01-01'),
                    ('1001','2026-07-22',13,'fattening','','2025-07-28')
                """);
            MybatisConfiguration config = new MybatisConfiguration();
            config.addMapper(StockStructureMapper.class);
            try (var session = new MybatisSqlSessionFactoryBuilder().build(config).openSession(connection);
                 var tenant = mockStatic(TenantHelper.class)) {
                tenant.when(TenantHelper::getTenantId).thenReturn("1001");
                var provider = new BreedIndicatorExportProvider(mock(IDashboardService.class),
                    session.getMapper(StockStructureMapper.class), mock(AggregateQueryMapper.class),
                    mock(IAgeBucketingService.class));
                var rows = provider.rows(new IndicatorExportQuery(
                    ExportGranularity.DAY, day.minusDays(1), day.plusDays(2), List.of()));
                assertThat(rows.get(0).values()).doesNotContainKey("x.over365MonthEnd");
                assertThat(rows.get(1).values())
                    .containsEntry("x.over365MonthEnd", 4)
                    .containsEntry("x.over365Week1", 2)
                    .containsEntry("x.over365Week2", 3)
                    .containsEntry("x.over365Week3", 1)
                    .containsEntry("x.over365Week4", 1);
                assertThat(rows.get(2).values()).containsEntry("x.over365MonthEnd", 0)
                    .containsEntry("x.over365Week1", 0);
                assertThat(rows.get(3).values()).containsEntry("x.over365Week1", 1);
            }
        }
    }
}
