package org.dromara.djs.plant.farm.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.service.DictService;
import org.dromara.common.core.utils.file.FileUtils;
import org.dromara.common.excel.utils.ExcelUtil;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.djs.plant.farm.domain.query.FarmTraceQuery;
import org.dromara.djs.plant.farm.domain.vo.FarmTraceExportVo;
import org.dromara.djs.plant.farm.domain.vo.FarmTraceVo;
import org.dromara.djs.plant.farm.excel.FarmTraceFullExcelWriter;
import org.dromara.djs.plant.farm.service.FarmTraceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequiredArgsConstructor
@RequestMapping("/djs/plant/farmTrace")
public class FarmTraceController {

    private final FarmTraceService trace;
    private final DictService dictService;

    @SaCheckPermission("djs:plant:farmTrace:list")
    @GetMapping("/list")
    public TableDataInfo<FarmTraceVo.Row> list(FarmTraceQuery query, PageQuery pageQuery) {
        var rows = trace.list(query);
        var page = pageQuery.build();
        long size = Math.max(1, page.getSize());
        int from = (int) Math.min(rows.size(), (page.getCurrent() - 1) * size);
        int to = (int) Math.min(rows.size(), from + size);
        return new TableDataInfo<>(rows.subList(from, to), rows.size());
    }

    @SaCheckPermission("djs:plant:farmTrace:list")
    @GetMapping("/{cycleId}")
    public R<FarmTraceVo.Detail> detail(@PathVariable Long cycleId) {
        return R.ok(trace.detail(cycleId));
    }

    @SaCheckPermission("djs:plant:farmTrace:export")
    @PostMapping("/export")
    public void export(FarmTraceQuery query, HttpServletResponse response) {
        var rows = trace.list(query).stream()
            .map(row -> new FarmTraceExportVo.ListRow(row.zoneName(), row.plotCode(), row.plotName(),
                row.cropName(), row.startDate(), row.endDate()))
            .toList();
        ExcelUtil.exportExcel(rows, "农事追溯列表", FarmTraceExportVo.ListRow.class, response);
    }

    @SaCheckPermission("djs:plant:farmTrace:export")
    @PostMapping("/exportFull")
    public void exportFull(FarmTraceQuery query, HttpServletResponse response) throws IOException {
        var cycles = trace.export(query);
        var typeLabels = dictService.getAllDictByDictType("djs_farm_work_type");
        FileUtils.setAttachmentResponseHeader(response, "农事全追溯_" + System.currentTimeMillis() + ".xlsx");
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet;charset=UTF-8");
        FarmTraceFullExcelWriter.write(cycles, typeLabels, response.getOutputStream());
    }

    @SaCheckPermission("djs:plant:farmTrace:export")
    @PostMapping("/{cycleId}/export")
    public void exportDetail(@PathVariable Long cycleId, HttpServletResponse response) {
        var rows = trace.detail(cycleId).records().stream()
            .map(row -> new FarmTraceExportVo.DetailRow(row.farmDate(), row.farmType(),
                row.remark(), String.join("、", row.teamNames()))).toList();
        ExcelUtil.exportExcel(rows, "农事追溯详情", FarmTraceExportVo.DetailRow.class, response);
    }
}
