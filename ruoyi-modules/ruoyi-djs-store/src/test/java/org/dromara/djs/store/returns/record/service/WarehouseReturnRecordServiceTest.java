package org.dromara.djs.store.returns.record.service;

import cn.hutool.extra.spring.SpringUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.dromara.common.core.service.DictService;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.store.returns.record.controller.WarehouseReturnRecordController;
import org.dromara.djs.store.returns.record.domain.query.ReturnRecordQuery;
import org.dromara.djs.store.returns.record.domain.vo.ReturnRecordVo;
import org.dromara.djs.store.returns.record.mapper.WarehouseReturnRecordMapper;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row.MissingCellPolicy;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.stream.IntStream;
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

    @Test
    void exportWritesListColumnsInOrderWithNumericQuantitiesAndBlankCells() throws IOException {
        try (var tenant = mockStatic(TenantHelper.class); var spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(DictService.class)).thenReturn(dictService);
            tenant.when(TenantHelper::getTenantId).thenReturn("1002");
            ReturnRecordQuery query = new ReturnRecordQuery();
            query.setReturnType(" unit ");
            query.setReturnOrgCode(" supplier ");
            query.setProductCategory(" pork ");
            query.setDateFrom(LocalDate.of(2026, 12, 1));
            query.setDateTo(LocalDate.of(2026, 12, 16));

            ReturnRecordVo row = new ReturnRecordVo();
            row.setReturnDate(LocalDate.of(2026, 12, 16));
            row.setReturnType("unit");
            row.setReturnOrgCode("supplier");
            row.setProductCategory("pork");
            row.setProductName("猪肉");
            row.setInboundQuantity(new BigDecimal("12.500"));
            row.setInboundUnit("kg");
            when(dictService.getDictLabel("djs_return_unit", "supplier")).thenReturn("合作单位");
            when(mapper.selectExport(eq("1002"), eq(query))).thenAnswer(invocation -> {
                ReturnRecordQuery filters = invocation.getArgument(1);
                assertThat(filters.getReturnType()).isEqualTo("unit");
                assertThat(filters.getReturnOrgCode()).isEqualTo("supplier");
                assertThat(filters.getProductCategory()).isEqualTo("pork");
                assertThat(filters.getEndTime()).isEqualTo("2026-12-17T00:00:00");
                return List.of(row);
            });

            var response = new MockHttpServletResponse();
            new WarehouseReturnRecordController(service).export(query, response);

            try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(response.getContentAsByteArray()))) {
                var sheet = workbook.getSheetAt(0);
                var header = sheet.getRow(0);
                assertThat(header.getLastCellNum()).isEqualTo((short) 14);
                assertThat(IntStream.range(0, 14).mapToObj(i -> header.getCell(i).getStringCellValue()).toList())
                    .containsExactly("退回日期", "退回类型", "退回门店", "退回单位", "产品类型", "产品名称", "规格",
                        "退回量", "退回量单位", "仓库确认入库量", "仓库确认入库量单位", "入库库位", "仓库丢弃量", "仓库丢弃量单位");
                var data = sheet.getRow(1);
                assertThat(data.getCell(0).getStringCellValue()).isEqualTo("2026-12-16");
                assertThat(data.getCell(1).getStringCellValue()).isEqualTo("单位退回");
                assertThat(data.getCell(3).getStringCellValue()).isEqualTo("合作单位");
                assertThat(data.getCell(4).getStringCellValue()).isEqualTo("猪肉产品");
                assertThat(data.getCell(7, MissingCellPolicy.RETURN_BLANK_AS_NULL)).isNull();
                assertThat(data.getCell(9).getCellType()).isEqualTo(CellType.NUMERIC);
                assertThat(data.getCell(9).getNumericCellValue()).isEqualTo(12.5);
                assertThat(data.getCell(9).getCellStyle().getDataFormatString()).isEqualTo("General");
            }
        }
    }
}
