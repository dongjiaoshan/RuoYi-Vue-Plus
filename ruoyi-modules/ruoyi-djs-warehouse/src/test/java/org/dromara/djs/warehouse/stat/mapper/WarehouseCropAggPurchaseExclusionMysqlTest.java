package org.dromara.djs.warehouse.stat.mapper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 作物日表排除纯外购地块货（V7 row101），真跑 {@link WarehouseStatAggregateMapper} 的注解 SQL。
 *
 * <p>这两条查询在一句里多次引用同一张表，MySQL 临时表做不到（Can't reopen table），所以在本机 MySQL 上
 * 建一个一次性库、跑完整库删掉，不碰任何业务库表。需显式提供 DJS_STAT_MYSQL_URL / USER / PASSWORD，
 * URL 只允许本机 3306 或隔离测试库 3316。</p>
 */
@Tag("local")
@Tag("dev")
@EnabledIfEnvironmentVariable(named = "DJS_STAT_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:(3306|3316)/.*")
@DisplayName("作物日表排除纯外购地块货（真 MySQL）")
class WarehouseCropAggPurchaseExclusionMysqlTest {

    private static final String TENANT = "1001";
    private static final String DAY = "2026-08-15";

    private Connection connection;
    private SqlSession session;
    private WarehouseStatAggregateMapper mapper;
    private String database;
    private long nextId;

    @BeforeEach
    void createScratchDatabase() throws SQLException {
        connection = DriverManager.getConnection(System.getenv("DJS_STAT_MYSQL_URL"),
            System.getenv("DJS_STAT_MYSQL_USER"), System.getenv("DJS_STAT_MYSQL_PASSWORD"));
        database = "djs_test_crop_agg_" + System.nanoTime();
        execute("CREATE DATABASE " + database);
        connection.setCatalog(database);
        execute("CREATE TABLE t_warehouse_stock_flow (id BIGINT PRIMARY KEY, tenant_id VARCHAR(20), del_flag CHAR(1), "
            + "product_id BIGINT, plot_id BIGINT, flow_type VARCHAR(32), change_quantity DECIMAL(16,3), flow_date DATETIME)");
        execute("CREATE TABLE t_warehouse_loss_flow (id BIGINT PRIMARY KEY, tenant_id VARCHAR(20), del_flag CHAR(1), "
            + "product_id BIGINT, plot_id BIGINT, loss_type VARCHAR(32), loss_weight DECIMAL(16,3), loss_date DATETIME)");
        execute("CREATE TABLE t_warehouse_planting_record (id BIGINT PRIMARY KEY, tenant_id VARCHAR(20), "
            + "del_flag CHAR(1), plot_id BIGINT, crop_id BIGINT, product_id BIGINT, plant_date DATE, harvest_date DATE)");
        execute("CREATE TABLE t_plant_crop_info (id BIGINT PRIMARY KEY, tenant_id VARCHAR(20), del_flag CHAR(1))");
        execute("CREATE TABLE t_plant_crop_product (id BIGINT PRIMARY KEY, tenant_id VARCHAR(20), del_flag CHAR(1), "
            + "crop_id BIGINT, product_id BIGINT)");
        execute("CREATE TABLE t_warehouse_product_info (id BIGINT PRIMARY KEY, tenant_id VARCHAR(20), del_flag CHAR(1))");
        // 地块 1~4 各种一茬，作物 = 地块号 × 100
        for (long plot = 1; plot <= 4; plot++) {
            execute("INSERT INTO t_warehouse_planting_record VALUES (" + plot + ",'1001','0'," + plot + ","
                + plot * 100 + ",NULL,'2026-05-01',NULL)");
        }

        MybatisConfiguration config = new MybatisConfiguration();
        config.setEnvironment(new Environment("crop-agg-fixtures",
            new JdbcTransactionFactory(), new SingleConnectionDataSource(connection, true)));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(WarehouseStatAggregateMapper.class);
        session = new MybatisSqlSessionFactoryBuilder().build(config).openSession(connection);
        mapper = session.getMapper(WarehouseStatAggregateMapper.class);
    }

    @AfterEach
    void dropScratchDatabase() throws SQLException {
        if (session != null) session.close();
        if (connection == null || connection.isClosed()) {
            connection = DriverManager.getConnection(System.getenv("DJS_STAT_MYSQL_URL"),
                System.getenv("DJS_STAT_MYSQL_USER"), System.getenv("DJS_STAT_MYSQL_PASSWORD"));
        }
        if (database != null) execute("DROP DATABASE IF EXISTS " + database);
        connection.close();
    }

    @Test
    @DisplayName("纯外购地块货：领用、退回、毛菜损耗都不进作物日表")
    void purchaseOnlyPlotGoodsAreExcluded() throws SQLException {
        flow(500, 1, "veg_purchase_in", "15", "0");
        flow(500, 1, "prod_pick_out", "5", "0");
        flow(500, 1, "prod_return_in", "1", "0");
        loss(500L, 1, "2");

        assertThat(mapper.selectCropFlowAgg(TENANT, DAY)).isEmpty();
        assertThat(mapper.selectCropLossAgg(TENANT, DAY)).isEmpty();
    }

    @Test
    @DisplayName("采摘入库记录已删时仍按纯外购排除")
    void deletedHarvestInboundDoesNotCount() throws SQLException {
        flow(500, 4, "veg_purchase_in", "15", "0");
        flow(500, 4, "veg_stock_in", "9", "1");
        flow(500, 4, "prod_pick_out", "5", "0");

        assertThat(mapper.selectCropFlowAgg(TENANT, DAY)).isEmpty();
    }

    @Test
    @DisplayName("同一（产品, 地块）既有采摘入库又有外购：照旧计入（两种采摘入库类型都认）")
    void mixedHarvestAndPurchaseStillCounts() throws SQLException {
        flow(600, 2, "veg_stock_in", "20", "0");
        flow(600, 2, "veg_purchase_in", "15", "0");
        flow(600, 2, "prod_pick_out", "7", "0");
        loss(600L, 2, "3");
        flow(700, 3, "veg_receive_in", "8", "0");
        flow(700, 3, "veg_purchase_in", "1", "0");
        flow(700, 3, "prod_pick_out", "4", "0");

        Map<Long, Map<String, Object>> flows = byCrop(mapper.selectCropFlowAgg(TENANT, DAY));
        assertThat(flows).containsOnlyKeys(200L, 300L);
        assertThat((BigDecimal) flows.get(200L).get("pickWeight")).isEqualByComparingTo("7");
        assertThat((BigDecimal) flows.get(300L).get("pickWeight")).isEqualByComparingTo("4");
        Map<Long, Map<String, Object>> losses = byCrop(mapper.selectCropLossAgg(TENANT, DAY));
        assertThat(losses).containsOnlyKeys(200L);
        assertThat((BigDecimal) losses.get(200L).get("vegHandleLoss")).isEqualByComparingTo("3");
    }

    @Test
    @DisplayName("没有外购入库的地块货不受影响（含无产品的存量损耗、同产品在别的地块有外购）")
    void nonPurchasedGoodsUnchanged() throws SQLException {
        flow(500, 1, "veg_purchase_in", "15", "0");
        // 同一产品在地块 3 没有任何入库记录（历史数据），领用照旧计入
        flow(500, 3, "prod_pick_out", "6", "0");
        flow(500, 1, "prod_pick_out", "5", "0");
        // 别的地块上已删的外购流水不触发排除
        flow(800, 2, "veg_purchase_in", "2", "1");
        flow(800, 2, "prod_pick_out", "2", "0");
        loss(null, 3, "1.5");

        Map<Long, Map<String, Object>> flows = byCrop(mapper.selectCropFlowAgg(TENANT, DAY));
        assertThat(flows).containsOnlyKeys(200L, 300L);
        assertThat((BigDecimal) flows.get(300L).get("pickWeight")).isEqualByComparingTo("6");
        assertThat((BigDecimal) flows.get(200L).get("pickWeight")).isEqualByComparingTo("2");
        Map<Long, Map<String, Object>> losses = byCrop(mapper.selectCropLossAgg(TENANT, DAY));
        assertThat(losses).containsOnlyKeys(300L);
        assertThat((BigDecimal) losses.get(300L).get("vegHandleLoss")).isEqualByComparingTo("1.5");
    }

    private static Map<Long, Map<String, Object>> byCrop(List<Map<String, Object>> rows) {
        Map<Long, Map<String, Object>> result = new HashMap<>();
        for (Map<String, Object> row : rows) {
            result.put(((Number) row.get("cropId")).longValue(), row);
        }
        return result;
    }

    private void flow(long productId, long plotId, String flowType, String qty, String delFlag) throws SQLException {
        execute("INSERT INTO t_warehouse_stock_flow VALUES (" + (++nextId) + ",'1001','" + delFlag + "'," + productId
            + "," + plotId + ",'" + flowType + "'," + qty + ",'" + DAY + " 10:00:00')");
    }

    private void loss(Long productId, long plotId, String weight) throws SQLException {
        execute("INSERT INTO t_warehouse_loss_flow VALUES (" + (++nextId) + ",'1001','0'," + productId + ","
            + plotId + ",'veg_handle_loss'," + weight + ",'" + DAY + " 10:00:00')");
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
