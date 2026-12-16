package org.dromara.djs.store.returns.record.service;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.service.DictService;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.store.returns.record.domain.query.ReturnRecordQuery;
import org.dromara.djs.store.returns.record.domain.vo.ReturnRecordVo;
import org.dromara.djs.store.returns.record.mapper.WarehouseReturnRecordMapper;
import org.dromara.djs.warehouse.report.WarehouseReportQuery;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

@Service
@RequiredArgsConstructor
public class WarehouseReturnRecordService {

    private static final Set<String> RETURN_TYPES = Set.of("store", "unit");
    private static final Set<String> PRODUCT_CATEGORIES = Set.of("white_bar", "vegetable", "pork");

    private final WarehouseReturnRecordMapper mapper;
    private final DictService dictService;

    public TableDataInfo<ReturnRecordVo> list(ReturnRecordQuery query, PageQuery page) {
        normalizeQuery(query);
        var result = mapper.selectList(WarehouseReportQuery.page(page, 20, 100), currentTenant(), query);
        fillOrganizationNames(result.getRecords());
        return TableDataInfo.build(result);
    }

    public List<ReturnRecordVo> export(ReturnRecordQuery query) {
        normalizeQuery(query);
        List<ReturnRecordVo> rows = mapper.selectExport(currentTenant(), query);
        fillOrganizationNames(rows);
        return rows;
    }

    private static String currentTenant() {
        return StringUtils.defaultIfBlank(TenantHelper.getTenantId(), "1001");
    }

    private static void normalizeQuery(ReturnRecordQuery query) {
        query.applyDateRange();
        query.setReturnType(option(query.getReturnType(), RETURN_TYPES, "退回类型无效"));
        query.setProductCategory(option(query.getProductCategory(), PRODUCT_CATEGORIES, "产品类型无效"));
        query.setReturnOrgCode(StringUtils.trimToNull(query.getReturnOrgCode()));
        validateParty(query);
    }

    private void fillOrganizationNames(List<ReturnRecordVo> rows) {
        Map<String, String> labels = new HashMap<>();
        for (ReturnRecordVo row : rows) {
            if (StringUtils.isNotBlank(row.getReturnOrgCode())) {
                row.setReturnOrgName(labels.computeIfAbsent(row.getReturnOrgCode(), key ->
                    StringUtils.defaultIfBlank(dictService.getDictLabel("djs_return_unit", key), key)));
            }
        }
    }

    private static void validateParty(ReturnRecordQuery query) {
        boolean storeSelected = query.getStoreId() != null;
        boolean orgSelected = query.getReturnOrgCode() != null;
        if ((storeSelected && ("unit".equals(query.getReturnType()) || orgSelected))
            || (orgSelected && "store".equals(query.getReturnType()))) {
            throw new ResponseStatusException(BAD_REQUEST, "退回类型、门店和退回单位筛选冲突");
        }
        if (storeSelected && query.getStoreId() <= 0) {
            throw new ResponseStatusException(BAD_REQUEST, "退回门店 ID 无效");
        }
    }

    private static String option(String input, Set<String> allowed, String error) {
        String value = StringUtils.trimToNull(input);
        if (value != null && !allowed.contains(value)) {
            throw new ResponseStatusException(BAD_REQUEST, error);
        }
        return value;
    }
}
