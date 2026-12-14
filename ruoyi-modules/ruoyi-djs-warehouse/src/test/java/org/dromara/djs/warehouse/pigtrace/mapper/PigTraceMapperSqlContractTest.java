package org.dromara.djs.warehouse.pigtrace.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceQuery;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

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
    }

    @Test
    void selectFlowsUsesReportConstraints() {
        String sql = sql("selectFlows");
        assertTrue(sql.contains("f.inout_type = ?"), sql);
        assertTrue(sql.contains("ORDER BY f.flow_date DESC, f.id DESC"), sql);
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
            params.put("inoutType", "OT");
        }
        return configuration.getMappedStatement("org.dromara.djs.warehouse.pigtrace.mapper.PigTraceMapper." + statement)
            .getBoundSql(params)
            .getSql().replaceAll("\s+", " ").trim();
    }
}
