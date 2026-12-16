package org.dromara.djs.store.returns.record.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.dromara.djs.store.returns.record.domain.query.ReturnRecordQuery;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("local")
@Tag("dev")
class WarehouseReturnRecordMapperSqlContractTest {

    @Test
    void selectListUsesReportConstraints() {
        String sql = sql("selectList");
        assertTrue(sql.contains("r.received_qty > 0"), sql);
        assertTrue(sql.contains("COALESCE(r.is_discard, 0) = 0"), sql);
        assertTrue(sql.contains("r.location_id IS NOT NULL"), sql);
        assertTrue(sql.contains("r.return_date < ?"), sql);
        assertTrue(sql.contains("p.belong_type = ?"), sql);
        assertTrue(sql.contains("r.return_unit = ?"), sql);
        assertEquals(sql, sql("selectExport"));
    }

    private String sql(String statement) {
        String resource = "mapper/store/WarehouseReturnRecordMapper.xml";
        Configuration configuration = new Configuration();
        try (var xml = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(xml, resource);
            new XMLMapperBuilder(xml, configuration, resource, configuration.getSqlFragments()).parse();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        var query = new ReturnRecordQuery();
        query.setReturnOrgCode("org");
        query.setProductCategory("white_bar");
        query.applyDateRange();
        return configuration.getMappedStatement("org.dromara.djs.store.returns.record.mapper.WarehouseReturnRecordMapper." + statement)
            .getBoundSql(Map.of("tenantId", "1001", "query", query, "marketingId", 1L, "inoutType", "OT"))
            .getSql().replaceAll("\s+", " ").trim();
    }
}
