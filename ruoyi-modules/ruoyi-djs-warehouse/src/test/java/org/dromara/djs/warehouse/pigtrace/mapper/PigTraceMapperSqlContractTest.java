package org.dromara.djs.warehouse.pigtrace.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceQuery;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("local")
@Tag("dev")
class PigTraceMapperSqlContractTest {

    @Test
    void selectListUsesReportConstraints() {
        String sql = sql("selectList");
        assertTrue(sql.contains("m.out_dest = 'slaughter'"), sql);
        assertTrue(sql.contains("t.finish_time IS NOT NULL"), sql);
        assertTrue(sql.contains("terminal_count = 2"), sql);
        assertTrue(sql.contains("report.processed = ?"), sql);
        assertTrue(sql.contains("t.age_days AS sale_age_days"), sql);
        assertTrue(sql.contains("pi.id = t.pig_id AND pi.tenant_id = t.tenant_id AND pi.del_flag = '0'"), sql);
        assertTrue(sql.contains("pi.wean_date IS NOT NULL AND pi.wean_weight > 0 AND t.out_weight IS NOT NULL"), sql);
        assertTrue(sql.contains("DATEDIFF(t.marketing_date, pi.wean_date) > 0"), sql);
        assertTrue(sql.contains("ROUND((t.out_weight - pi.wean_weight) * 1000 / DATEDIFF(t.marketing_date, pi.wean_date), 1)"), sql);
        assertTrue(sql.contains("END AS daily_gain"), sql);
    }

    @Test
    void selectWhiteBarsUsesReportConstraints() {
        String sql = sql("selectWhiteBars");
        assertTrue(sql.contains("legacy_cuts"), sql);
        assertTrue(sql.contains("cut_status = 'done'"), sql);
        assertTrue(sql.contains("f.white_bar_no"), sql);
    }

    @Test
    void selectStockUsesReportConstraints() {
        String sql = sql("selectStock");
        assertTrue(sql.contains("s.product_stock > 0"), sql);
        assertTrue(sql.contains("ORDER BY s.id DESC"), sql);
        assertTrue(sql.contains("s.product_name LIKE"), sql);
    }

    @Test
    void selectFlowsUsesReportConstraints() {
        String sql = sql("selectFlows");
        assertTrue(sql.contains("f.inout_type = ?"), sql);
        assertTrue(sql.contains("ORDER BY f.flow_date DESC, f.id DESC"), sql);
        assertTrue(sql.contains("f.warehouse_id = ?"), sql);
        assertTrue(sql.contains("f.stock_out_dest = ?"), sql);
        assertTrue(sql.contains("s.id = ?"), sql);
        assertTrue(sql.contains("l.location_code IS NULL OR l.location_code != ?"), sql);
        assertTrue(sql.contains("白条分割出库 cut_id=%"), sql);
    }

    @Test
    void optionsUseTheSameFlowScopeWithoutApplyingFilters() {
        String sql = sql("selectFlowOptionValues");
        assertTrue(sql.contains("SELECT DISTINCT"), sql);
        assertTrue(sql.contains("l.location_code IS NULL OR l.location_code != ?"), sql);
        assertTrue(sql.contains("白条分割出库 cut_id=%"), sql);
        assertFalse(sql.contains("f.inout_type = ?"), sql);
        assertFalse(sql.contains("f.stock_out_dest = ?"), sql);
    }

    private String sql(String statement) {
        String resource = "mapper/warehouse/PigTraceMapper.xml";
        Configuration configuration = new Configuration();
        try (var xml = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(xml, resource);
            new XMLMapperBuilder(xml, configuration, resource, configuration.getSqlFragments()).parse();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        var query = new PigTraceQuery();
        query.setProcessed(false);
        query.applyDateRange();
        Map<String, Object> params = new HashMap<>();
        params.put("tenantId", "1001");
        if ("selectList".equals(statement)) {
            params.put("query", query);
        } else {
            params.put("marketingId", 1L);
            if ("selectFlows".equals(statement)) {
                params.put("filter", Map.of("inoutType", "OT", "locationId", 3L, "outDest", "ship_dock", "storeId", 9L));
            }
            params.put("productName", "猪肉");
        }
        return configuration.getMappedStatement("org.dromara.djs.warehouse.pigtrace.mapper.PigTraceMapper." + statement)
            .getBoundSql(params)
            .getSql().replaceAll("\\s+", " ").trim();
    }
}
