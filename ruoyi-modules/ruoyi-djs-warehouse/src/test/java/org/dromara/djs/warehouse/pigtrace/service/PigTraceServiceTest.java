package org.dromara.djs.warehouse.pigtrace.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.dromara.common.core.service.DictService;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceFlowQuery;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceFlowOptions;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceFlowVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceStockVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.WhiteBarVo;
import org.dromara.djs.warehouse.pigtrace.mapper.PigTraceMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("local")
@Tag("dev")
class PigTraceServiceTest {

    private final PigTraceMapper mapper = mock(PigTraceMapper.class);
    private final DictService dictService = mock(DictService.class);
    private final PigTraceService service = new PigTraceService(mapper, dictService);

    @Test
    void paginatedStockContainsRowsAndKeepsTotal() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("1001");
            when(mapper.existsMarketing("1001", 1L)).thenReturn(true);
            PigTraceStockVo stock = new PigTraceStockVo();
            stock.setStockId("11");
            when(mapper.selectStock(notNull(), eq("1001"), eq(1L), eq("猪肉"))).thenAnswer(invocation -> {
                IPage<?> page = invocation.getArgument(0);
                assertThat(page.getSize()).isEqualTo(10);
                assertThat(page.getCurrent()).isEqualTo(2);
                page.setTotal(11);
                return List.of(stock);
            });

            var response = service.stock(1L, " 猪肉 ", new PageQuery(500, 2));
            assertThat(response.getRows()).containsExactly(stock);
            assertThat(response.getTotal()).isEqualTo(11);
            service.stockExport(1L, " 猪肉 ");
            verify(mapper).selectStock(null, "1001", 1L, "猪肉");
        }
    }

    @Test
    void paginatedFlowsKeepRowsAndUseTheOutboundDictionary() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("1001");
            when(mapper.existsMarketing("1001", 1L)).thenReturn(true);
            PigTraceFlowVo flow = new PigTraceFlowVo();
            flow.setOutDest("ship_dock");
            var filter = new PigTraceFlowQuery();
            filter.setInoutType("OT");
            filter.setLocationId(3L);
            filter.setOutDest(" ship_dock ");
            filter.setStoreId(9L);
            when(mapper.selectFlows(notNull(), eq("1001"), eq(1L), eq(filter))).thenAnswer(invocation -> {
                IPage<?> page = invocation.getArgument(0);
                assertThat(page.getSize()).isEqualTo(20);
                page.setTotal(3);
                return List.of(flow);
            });
            when(dictService.getDictLabel("djs_stock_out_dest", "ship_dock")).thenReturn("发货月台");

            var response = service.flows(1L, filter, new PageQuery(null, null));
            assertThat(response.getRows()).containsExactly(flow);
            assertThat(response.getTotal()).isEqualTo(3);
            assertThat(flow.getOutDestLabel()).isEqualTo("发货月台");
            assertThat(filter.getOutDest()).isEqualTo("ship_dock");
            service.flowsExport(1L, filter);
            verify(mapper).selectFlows(null, "1001", 1L, filter);
        }
    }

    @Test
    void flowOptionsDeduplicateValuesAndUseDictionaryLabels() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("1002");
            when(mapper.existsMarketing("1002", 1L)).thenReturn(true);
            var row = new PigTraceFlowOptions.Values();
            row.setLocationId("9200000000000000001");
            row.setLocationName("发货月台");
            row.setOutDest("ship_dock");
            row.setStoreId("9200000000000000002");
            row.setStoreName("一店");
            when(mapper.selectFlowOptionValues("1002", 1L)).thenReturn(List.of(row, row, new PigTraceFlowOptions.Values()));
            when(dictService.getDictLabel("djs_stock_out_dest", "ship_dock")).thenReturn("门店发货");

            var options = service.flowOptions(1L);
            assertThat(options.locations()).containsExactly(new PigTraceFlowOptions.Option("9200000000000000001", "发货月台"));
            assertThat(options.outDests()).containsExactly(new PigTraceFlowOptions.Option("ship_dock", "门店发货"));
            assertThat(options.stores()).containsExactly(new PigTraceFlowOptions.Option("9200000000000000002", "一店"));
        }
    }

    @Test
    void lossRequiresCompletionAndYieldRequiresPositiveInput() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("1001");
            when(mapper.existsMarketing("1001", 1L)).thenReturn(true);
            WhiteBarVo unfinished = cut("40", "32", false);
            WhiteBarVo completed = cut("40", "32", true);
            WhiteBarVo zeroInput = cut("0", "0", true);
            when(mapper.selectWhiteBars("1001", 1L)).thenReturn(List.of(unfinished, completed, zeroInput));

            service.whiteBars(1L);

            assertThat(unfinished.getCutLossWeight()).isNull();
            assertThat(unfinished.getCutRate()).isEqualByComparingTo("0.8");
            assertThat(completed.getCutLossWeight()).isEqualByComparingTo("8");
            assertThat(zeroInput.getCutRate()).isNull();
        }
    }

    @Test
    void lookupUsesCurrentTenantAndRejectsUnknownMarketing() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("1002");
            when(mapper.existsMarketing("1001", 1L)).thenReturn(true);

            assertThatThrownBy(() -> service.whiteBars(1L))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
        }
    }

    private static WhiteBarVo cut(String input, String output, boolean done) {
        WhiteBarVo row = new WhiteBarVo();
        row.setCutTotalWeight(new BigDecimal(input));
        row.setCutProductWeight(new BigDecimal(output));
        row.setCutCompleted(done);
        return row;
    }
}
