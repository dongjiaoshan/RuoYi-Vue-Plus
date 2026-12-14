package org.dromara.djs.store.returns.record.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.dromara.common.core.service.DictService;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.store.returns.record.domain.query.ReturnRecordQuery;
import org.dromara.djs.store.returns.record.domain.vo.ReturnRecordVo;
import org.dromara.djs.store.returns.record.mapper.WarehouseReturnRecordMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("local")
@Tag("dev")
class WarehouseReturnRecordServiceTest {

    private final WarehouseReturnRecordMapper mapper = mock(WarehouseReturnRecordMapper.class);
    private final DictService dictService = mock(DictService.class);
    private final WarehouseReturnRecordService service = new WarehouseReturnRecordService(mapper, dictService);

    @Test
    void incompatiblePartyFiltersAreRejectedBeforeTheQuery() {
        ReturnRecordQuery query = new ReturnRecordQuery();
        query.setReturnType("unit");
        query.setStoreId(1L);

        assertThatThrownBy(() -> service.list(query, new PageQuery(null, null)))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        verifyNoInteractions(mapper);
    }

    @Test
    void dateRangeIncludesEndOfMonthAndUnknownOrganizationKeepsItsCode() {
        try (var tenant = mockStatic(TenantHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn("1002");
            ReturnRecordQuery query = new ReturnRecordQuery();
            query.setDateFrom(LocalDate.of(2026, 1, 31));
            query.setDateTo(LocalDate.of(2026, 1, 31));
            ReturnRecordVo row = new ReturnRecordVo();
            row.setReturnOrgCode("legacy-org");
            Page<ReturnRecordVo> result = new Page<>();
            result.setTotal(1);
            result.setRecords(List.of(row));
            when(mapper.selectList(any(), eq("1002"), eq(query))).thenAnswer(invocation -> {
                ReturnRecordQuery filters = invocation.getArgument(2);
                assertThat(filters.getStartTime()).isEqualTo("2026-01-31T00:00:00");
                assertThat(filters.getEndTime()).isEqualTo("2026-02-01T00:00:00");
                return result;
            });

            var response = service.list(query, new PageQuery(null, null));
            assertThat(response.getRows()).containsExactly(row);
            assertThat(row.getReturnOrgName()).isEqualTo("legacy-org");
        }
    }
}
