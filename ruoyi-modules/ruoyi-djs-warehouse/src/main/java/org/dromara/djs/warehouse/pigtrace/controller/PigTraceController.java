package org.dromara.djs.warehouse.pigtrace.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.idev.excel.annotation.ExcelProperty;
import jakarta.servlet.http.HttpServletResponse;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.excel.utils.ExcelUtil;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceFlowQuery;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceQuery;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceFlowOptions;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceFlowVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceStockVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.WhiteBarVo;
import org.dromara.djs.warehouse.pigtrace.service.PigTraceService;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/djs/warehouse/pigTrace")
public class PigTraceController {

    private static final DateTimeFormatter EXCEL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final PigTraceService service;

    @SaCheckPermission("djs:warehouse:pigTrace:list")
    @GetMapping("/list")
    public TableDataInfo<PigTraceVo> list(PigTraceQuery query, PageQuery page) {
        return service.list(query, page);
    }

    @SaCheckPermission("djs:warehouse:pigTrace:query")
    @GetMapping("/{marketingId}/white-bars")
    public R<List<WhiteBarVo>> whiteBars(@PathVariable long marketingId) {
        return R.ok(service.whiteBars(marketingId));
    }

    @SaCheckPermission("djs:warehouse:pigTrace:query")
    @GetMapping("/{marketingId}/stock")
    public TableDataInfo<PigTraceStockVo> stock(@PathVariable long marketingId,
                                              @RequestParam(required = false) String productName, PageQuery page) {
        return service.stock(marketingId, productName, page);
    }

    @SaCheckPermission("djs:warehouse:pigTrace:query")
    @GetMapping("/{marketingId}/flows")
    public TableDataInfo<PigTraceFlowVo> flows(@PathVariable long marketingId,
                                               PigTraceFlowQuery filter, PageQuery page) {
        return service.flows(marketingId, filter, page);
    }

    @SaCheckPermission("djs:warehouse:pigTrace:query")
    @GetMapping("/{marketingId}/flowOptions")
    public R<PigTraceFlowOptions> flowOptions(@PathVariable long marketingId) {
        return R.ok(service.flowOptions(marketingId));
    }

    @SaCheckPermission("djs:warehouse:pigTrace:export")
    @Log(title = "猪只全流程追溯库存", businessType = BusinessType.EXPORT)
    @PostMapping("/{marketingId}/stock/export")
    public void exportStock(@PathVariable long marketingId, @RequestParam(required = false) String productName,
                            HttpServletResponse response) {
        List<StockExportRow> rows = service.stockExport(marketingId, productName).stream()
            .map(row -> new StockExportRow(row.getProductName(), quantityText(row.getStockQuantity(), row.getUnit()),
                row.getEarNo(), row.getLocationName())).toList();
        ExcelUtil.exportExcel(rows, "猪只库存", StockExportRow.class, response);
    }

    @SaCheckPermission("djs:warehouse:pigTrace:export")
    @Log(title = "猪只全流程追溯出入库", businessType = BusinessType.EXPORT)
    @PostMapping("/{marketingId}/flows/export")
    public void exportFlows(@PathVariable long marketingId, PigTraceFlowQuery filter,
                            HttpServletResponse response) {
        List<FlowExportRow> rows = service.flowsExport(marketingId, filter).stream()
            .map(row -> new FlowExportRow(formatTime(row.getFlowTime()), row.getProductName(),
                "IN".equals(row.getInoutType()) ? "入库" : "出库", quantityText(row.getQuantity(), row.getUnit()),
                row.getLocationName(), row.getOutDestLabel(), row.getStoreName())).toList();
        ExcelUtil.exportExcel(rows, "猪只出入库流水", FlowExportRow.class, response);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<R<Void>> reportError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(R.fail(error.getStatusCode().value(), error.getReason()));
    }

    @ExceptionHandler({BindException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<R<Void>> invalidParameter() {
        return ResponseEntity.badRequest().body(R.fail(400, "追溯查询参数格式错误"));
    }

    private static String formatTime(LocalDateTime value) {
        return value == null ? null : value.format(EXCEL_TIME);
    }

    private static String quantityText(BigDecimal quantity, String unit) {
        if (quantity == null) {
            return null;
        }
        String amount = quantity.stripTrailingZeros().toPlainString();
        return StringUtils.isBlank(unit) ? amount : amount + " " + unit;
    }

    @Getter
    @AllArgsConstructor
    public static class StockExportRow {
        @ExcelProperty("产品名称")
        private final String productName;
        @ExcelProperty("库存重量")
        private final String quantity;
        @ExcelProperty("猪只耳号")
        private final String earNo;
        @ExcelProperty("库位")
        private final String locationName;
    }

    @Getter
    @AllArgsConstructor
    public static class FlowExportRow {
        @ExcelProperty("记录时间")
        private final String flowTime;
        @ExcelProperty("产品名称")
        private final String productName;
        @ExcelProperty("出入库类型")
        private final String inoutType;
        @ExcelProperty("出入库重量")
        private final String quantity;
        @ExcelProperty("出入库库位")
        private final String locationName;
        @ExcelProperty("出库去向")
        private final String outDest;
        @ExcelProperty("出库门店")
        private final String storeName;
    }
}
