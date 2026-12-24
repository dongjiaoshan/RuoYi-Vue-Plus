package org.dromara.djs.warehouse.veg.mapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 采摘明细统计来源的 SQL 契约：采摘活动按去向拆成「采摘活动-销售」和「采摘活动-采摘入库」，
 * 筛选与列表用同一个派生值。注解 SQL 单测 mock 打不到，用原文断言。
 */
@Tag("local")
@Tag("dev")
@DisplayName("采摘明细统计来源 SQL 契约")
class PickDetailStatSourceSqlContractTest {

    @Test
    void activityRowsSplitBySaleAndInbound() {
        String sql = HandleRecordMapper.PICK_DETAIL_SQL;
        assertThat(sql).contains("'1'                 AS statSource")
            .contains("CASE WHEN a.pick_dest = 'sale' THEN '2' ELSE '3' END AS statSource")
            .contains("AND t.statSource = #{q.statSource}");
    }
}
