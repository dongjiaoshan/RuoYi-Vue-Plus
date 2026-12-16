package org.dromara.djs.store.returns.record.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.idev.excel.annotation.ExcelProperty;
import jakarta.servlet.http.HttpServletResponse;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.excel.utils.ExcelUtil;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.djs.store.returns.record.domain.query.ReturnRecordQuery;
import org.dromara.djs.store.returns.record.domain.vo.ReturnRecordVo;
import org.dromara.djs.store.returns.record.service.WarehouseReturnRecordService;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/djs/warehouse/returnRecord")
public class WarehouseReturnRecordController {

    private final WarehouseReturnRecordService service;

    @SaCheckPermission("djs:warehouse:returnRecord:list")
    @GetMapping("/list")
    public TableDataInfo<ReturnRecordVo> list(ReturnRecordQuery query, PageQuery page) {
        return service.list(query, page);
    }

    @SaCheckPermission("djs:warehouse:returnRecord:export")
    @Log(title = "退回记录", businessType = BusinessType.EXPORT)
    @PostMapping("/export")
    public void export(ReturnRecordQuery query, HttpServletResponse response) {
        List<ExportRow> rows = service.export(query).stream().map(ExportRow::from).toList();
        ExcelUtil.exportExcel(rows, "退回记录", ExportRow.class, response);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<R<Void>> reportError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(R.fail(error.getStatusCode().value(), error.getReason()));
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<R<Void>> invalidParameter() {
        return ResponseEntity.badRequest().body(R.fail(400, "退回记录查询参数格式错误"));
    }

    @Getter
    @AllArgsConstructor
    public static class ExportRow {
        @ExcelProperty(value = "退回日期", index = 0)
        private final String returnDate;
        @ExcelProperty(value = "退回类型", index = 1)
        private final String returnType;
        @ExcelProperty(value = "退回门店", index = 2)
        private final String storeName;
        @ExcelProperty(value = "退回单位", index = 3)
        private final String returnOrgName;
        @ExcelProperty(value = "产品类型", index = 4)
        private final String productCategory;
        @ExcelProperty(value = "产品名称", index = 5)
        private final String productName;
        @ExcelProperty(value = "规格", index = 6)
        private final String productSpec;
        @ExcelProperty(value = "退回量", index = 7)
        private final BigDecimal returnQuantity;
        @ExcelProperty(value = "退回量单位", index = 8)
        private final String returnQuantityUnit;
        @ExcelProperty(value = "仓库确认入库量", index = 9)
        private final BigDecimal inboundQuantity;
        @ExcelProperty(value = "仓库确认入库量单位", index = 10)
        private final String inboundUnit;
        @ExcelProperty(value = "入库库位", index = 11)
        private final String locationName;
        @ExcelProperty(value = "仓库丢弃量", index = 12)
        private final BigDecimal discardQuantity;
        @ExcelProperty(value = "仓库丢弃量单位", index = 13)
        private final String discardUnit;

        private static ExportRow from(ReturnRecordVo row) {
            String returnType = switch (row.getReturnType()) {
                case "store" -> "门店退回";
                case "unit" -> "单位退回";
                case null, default -> null;
            };
            String category = switch (row.getProductCategory()) {
                case "white_bar" -> "白条产品";
                case "vegetable" -> "果蔬产品";
                case "pork" -> "猪肉产品";
                case null -> null;
                case "" -> null;
                default -> "其他产品";
            };
            return new ExportRow(row.getReturnDate() == null ? null : row.getReturnDate().toString(), returnType,
                row.getStoreName(), row.getReturnOrgName(), category, row.getProductName(), row.getProductSpec(),
                quantity(row.getReturnQuantity()), row.getReturnQuantityUnit(), quantity(row.getInboundQuantity()),
                row.getInboundUnit(), row.getLocationName(), quantity(row.getDiscardQuantity()), row.getDiscardUnit());
        }

        private static BigDecimal quantity(BigDecimal value) {
            return value == null ? null : value.stripTrailingZeros();
        }
    }
}
