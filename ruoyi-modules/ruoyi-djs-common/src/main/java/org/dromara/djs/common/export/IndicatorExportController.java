package org.dromara.djs.common.export;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.utils.file.FileUtils;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 生产指标导出（D-0234）。业务员导出后自己借助 AI 做看板，系统内不做看板。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/djs/stat/export")
public class IndicatorExportController {

    private final IndicatorExportService exportService;
    private final ExportStoreScope storeScope;

    /** 可选板块：编码到中文名，按文件中的顺序。 */
    @SaCheckPermission("djs:stat:export:export")
    @GetMapping("/domains")
    public R<Map<String, String>> domains() {
        Map<String, String> domains = new LinkedHashMap<>();
        exportService.domains().forEach(provider -> domains.put(provider.domain(), provider.label()));
        return R.ok(domains);
    }

    /** 门店选项：当前账号可见的门店（编号、名称），只用于导出页的门店筛选。 */
    @SaCheckPermission("djs:stat:export:export")
    @GetMapping("/stores")
    public R<List<Map<String, Object>>> stores() {
        List<Map<String, Object>> stores = storeScope.visibleStores(List.of()).stream()
            .map(store -> Map.<String, Object>of("id", String.valueOf(store.getId()), "name", store.getStoreName()))
            .toList();
        return R.ok(stores);
    }

    /**
     * 导出 Excel。
     *
     * @param domains     板块编码，可多选：breed / plant / warehouse / store
     * @param granularity DAY / MONTH / YEAR
     * @param from        开始日期（含）
     * @param to          结束日期（含）
     * @param storeIds    门店筛选，不传为全部门店
     */
    @Log(title = "生产指标导出", businessType = BusinessType.EXPORT)
    @SaCheckPermission("djs:stat:export:export")
    @PostMapping
    public void export(@RequestParam List<String> domains,
                       @RequestParam ExportGranularity granularity,
                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       @RequestParam(required = false) List<Long> storeIds,
                       HttpServletResponse response) throws IOException {
        IndicatorExportQuery query = new IndicatorExportQuery(granularity, from, to, storeIds == null ? List.of() : storeIds);
        // 先在内存里生成：校验或取数出错时还没写下载头，前端能收到带原因的 JSON 报错。
        ByteArrayOutputStream book = new ByteArrayOutputStream();
        exportService.export(query, domains, book);
        FileUtils.setAttachmentResponseHeader(response, exportService.filename(query));
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet;charset=UTF-8");
        book.writeTo(response.getOutputStream());
    }
}
