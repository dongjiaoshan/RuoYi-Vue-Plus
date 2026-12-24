package org.dromara.djs.warehouse.pigtrace.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.service.DictService;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceFlowQuery;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceQuery;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceFlowOptions;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceFlowOptions.Option;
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
import java.util.LinkedHashMap;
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

    public TableDataInfo<PigTraceStockVo> stock(long marketingId, String productName, PageQuery requestedPage) {
        Page<PigTraceStockVo> page = WarehouseReportQuery.page(requestedPage, 10, 10);
        page.setOptimizeCountSql(false);
        List<PigTraceStockVo> rows = mapper.selectStock(page, requireMarketing(marketingId), marketingId, StringUtils.trimToNull(productName));
        return new TableDataInfo<>(rows, page.getTotal());
    }

    public List<PigTraceStockVo> stockExport(long marketingId, String productName) {
        return mapper.selectStock(null, requireMarketing(marketingId), marketingId, StringUtils.trimToNull(productName));
    }

    public TableDataInfo<PigTraceFlowVo> flows(long marketingId, PigTraceFlowQuery filter, PageQuery requestedPage) {
        Page<PigTraceFlowVo> page = WarehouseReportQuery.page(requestedPage, 20, 100);
        page.setOptimizeCountSql(false);
        List<PigTraceFlowVo> rows = mapper.selectFlows(page, requireMarketing(marketingId), marketingId, normalizeFlowQuery(filter));
        decorateFlows(rows);
        return new TableDataInfo<>(rows, page.getTotal());
    }

    public List<PigTraceFlowVo> flowsExport(long marketingId, PigTraceFlowQuery filter) {
        List<PigTraceFlowVo> rows = mapper.selectFlows(null, requireMarketing(marketingId), marketingId, normalizeFlowQuery(filter));
        decorateFlows(rows);
        return rows;
    }

    public PigTraceFlowOptions flowOptions(long marketingId) {
        List<PigTraceFlowOptions.Values> values = mapper.selectFlowOptionValues(requireMarketing(marketingId), marketingId);
        Map<String, String> locations = new LinkedHashMap<>();
        Map<String, String> outDests = new LinkedHashMap<>();
        Map<String, String> stores = new LinkedHashMap<>();
        for (PigTraceFlowOptions.Values row : values) {
            if (row.getLocationId() != null) {
                locations.putIfAbsent(row.getLocationId(), StringUtils.defaultIfBlank(row.getLocationName(), row.getLocationId()));
            }
            outDestLabel(row.getOutDest(), outDests);
            if (row.getStoreId() != null) {
                stores.putIfAbsent(row.getStoreId(), StringUtils.defaultIfBlank(row.getStoreName(), row.getStoreId()));
            }
        }
        return new PigTraceFlowOptions(options(locations), options(outDests), options(stores));
    }

    private static List<Option> options(Map<String, String> labels) {
        return labels.entrySet().stream().map(entry -> new Option(entry.getKey(), entry.getValue())).toList();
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

    private static PigTraceFlowQuery normalizeFlowQuery(PigTraceFlowQuery filter) {
        String direction = StringUtils.trimToNull(filter.getInoutType());
        if (direction != null && !"IN".equals(direction) && !"OT".equals(direction)) {
            throw new ResponseStatusException(BAD_REQUEST, "出入库类型只能是 IN 或 OT");
        }
        filter.setInoutType(direction);
        filter.setOutDest(StringUtils.trimToNull(filter.getOutDest()));
        return filter;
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
