package org.dromara.djs.warehouse.pigtrace.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.service.DictService;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceQuery;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceFlowVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceStockVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.WhiteBarVo;
import org.dromara.djs.warehouse.pigtrace.mapper.PigTraceMapper;
import org.dromara.djs.warehouse.report.WarehouseReportQuery;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
@RequiredArgsConstructor
public class PigTraceService {

    private final PigTraceMapper mapper;
    private final DictService dictService;

    public TableDataInfo<PigTraceVo> list(PigTraceQuery query, PageQuery requestedPage) {
        query.applyDateRange();
        query.setEarNo(StringUtils.trimToNull(query.getEarNo()));
        Page<PigTraceVo> page = WarehouseReportQuery.page(requestedPage, 20, 100);
        page.setOptimizeCountSql(false);
        return TableDataInfo.build(mapper.selectList(page, currentTenant(), query));
    }

    public List<WhiteBarVo> whiteBars(long marketingId) {
        String tenant = requireMarketing(marketingId);
        List<WhiteBarVo> rows = mapper.selectWhiteBars(tenant, marketingId);
        Map<String, String> labels = new HashMap<>();
        for (WhiteBarVo row : rows) {
            row.setOutDestLabel(outDestLabel(row.getOutDest(), labels));
            BigDecimal input = row.getCutTotalWeight();
            BigDecimal output = row.getCutProductWeight();
            if (input == null || output == null) {
                continue;
            }
            if (row.isCutCompleted()) {
                row.setCutLossWeight(input.subtract(output));
            }
            if (input.signum() > 0) {
                row.setCutRate(output.divide(input, 6, RoundingMode.HALF_UP));
            }
        }
        return rows;
    }

    public TableDataInfo<PigTraceStockVo> stock(long marketingId, PageQuery requestedPage) {
        Page<PigTraceStockVo> page = WarehouseReportQuery.page(requestedPage, 10, 10);
        page.setOptimizeCountSql(false);
        List<PigTraceStockVo> rows = mapper.selectStock(page, requireMarketing(marketingId), marketingId);
        return new TableDataInfo<>(rows, page.getTotal());
    }

    public List<PigTraceStockVo> stockExport(long marketingId) {
        return mapper.selectStock(null, requireMarketing(marketingId), marketingId);
    }

    public TableDataInfo<PigTraceFlowVo> flows(long marketingId, String inoutType, PageQuery requestedPage) {
        Page<PigTraceFlowVo> page = WarehouseReportQuery.page(requestedPage, 20, 100);
        page.setOptimizeCountSql(false);
        List<PigTraceFlowVo> rows = mapper.selectFlows(page, requireMarketing(marketingId), marketingId, direction(inoutType));
        decorateFlows(rows);
        return new TableDataInfo<>(rows, page.getTotal());
    }

    public List<PigTraceFlowVo> flowsExport(long marketingId, String inoutType) {
        List<PigTraceFlowVo> rows = mapper.selectFlows(null, requireMarketing(marketingId), marketingId, direction(inoutType));
        decorateFlows(rows);
        return rows;
    }

    private String requireMarketing(long marketingId) {
        String tenant = currentTenant();
        if (marketingId <= 0) {
            throw new ResponseStatusException(BAD_REQUEST, "出栏记录 ID 无效");
        }
        if (!mapper.existsMarketing(tenant, marketingId)) {
            throw new ResponseStatusException(NOT_FOUND, "送宰出栏记录不存在");
        }
        return tenant;
    }

    private static String currentTenant() {
        return StringUtils.defaultIfBlank(TenantHelper.getTenantId(), "1001");
    }

    private static String direction(String inoutType) {
        String value = StringUtils.trimToNull(inoutType);
        if (value != null && !"IN".equals(value) && !"OT".equals(value)) {
            throw new ResponseStatusException(BAD_REQUEST, "出入库类型只能是 IN 或 OT");
        }
        return value;
    }

    private void decorateFlows(List<PigTraceFlowVo> rows) {
        Map<String, String> labels = new HashMap<>();
        for (PigTraceFlowVo row : rows) {
            row.setOutDestLabel(outDestLabel(row.getOutDest(), labels));
        }
    }

    private String outDestLabel(String value, Map<String, String> labels) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        return labels.computeIfAbsent(value,
            key -> StringUtils.defaultIfBlank(dictService.getDictLabel("djs_stock_out_dest", key), key));
    }
}
