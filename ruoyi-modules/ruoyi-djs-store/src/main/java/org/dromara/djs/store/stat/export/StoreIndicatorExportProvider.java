package org.dromara.djs.store.stat.export;

import lombok.RequiredArgsConstructor;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.common.export.ExportGranularity;
import org.dromara.djs.common.export.ExportPeriods;
import org.dromara.djs.common.export.ExportStoreScope;
import org.dromara.djs.common.export.ExportPeriods.Period;
import org.dromara.djs.common.export.IndicatorExportProvider;
import org.dromara.djs.common.export.IndicatorExportQuery;
import org.dromara.djs.common.export.IndicatorExportRow;
import org.dromara.djs.common.export.IndicatorValues;
import org.dromara.djs.common.store.domain.Store;
import org.dromara.djs.store.stat.domain.StoreIndicatorPeriod;
import org.dromara.djs.store.stat.domain.StoreProductionIndicatorVo;
import org.dromara.djs.store.stat.export.StoreDemandFulfillment.ProductDemand;
import org.dromara.djs.store.stat.mapper.StoreExportMapper;
import org.dromara.djs.store.stat.mapper.StoreExportMapper.FulfillmentDemand;
import org.dromara.djs.store.stat.mapper.StoreExportMapper.StoreProduct;
import org.dromara.djs.store.stat.service.StoreProductionIndicatorService;
import org.dromara.djs.warehouse.demand.core.DemandArrivedQuantityFiller;
import org.dromara.djs.warehouse.stat.export.DemandMetrics;
import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper;
import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper.DemandLine;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 门店板块导出：每期每家门店一行，取门店生产指标（与后台、小程序同源，含门店权限过滤）。
 *
 * <p>看板额外指标（字段加 {@code x.} 前缀，D-0235 / D-0237）：需求类按需求日从需求单现算，规则与仓库板块相同；
 * 果蔬品类数按到店日去重。</p>
 */
@Component
@RequiredArgsConstructor
public class StoreIndicatorExportProvider implements IndicatorExportProvider {

    private static final String DEFAULT_TENANT = "1001";
    private static final int ARRIVAL_BATCH_SIZE = 1000;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final StoreProductionIndicatorService indicatorService;
    private final ExportStoreScope storeScope;
    private final WarehouseExportMapper demandMapper;
    private final StoreExportMapper exportMapper;
    private final DemandArrivedQuantityFiller arrivedQuantityFiller;

    @Override
    public String domain() {
        return "store";
    }

    @Override
    public String label() {
        return "门店";
    }

    @Override
    public int order() {
        return 4;
    }

    @Override
    public boolean perStore() {
        return true;
    }

    @Override
    public List<IndicatorExportRow> rows(IndicatorExportQuery query) {
        List<Period> periods = ExportPeriods.of(query);
        LocalDate start = periods.getFirst().start();
        LocalDate end = periods.getLast().end();
        StoreIndicatorPeriod period = StoreIndicatorPeriod.valueOf(query.granularity().name());
        Map<String, StoreProductionIndicatorVo> indicators = new HashMap<>();
        for (StoreProductionIndicatorVo row : indicatorService.query(null, start, end, period)) {
            indicators.put(key(row.getStoreId(), row.getPeriodStart()), row);
        }
        List<Store> stores = storeScope.visibleStores(query.storeIds());
        String tenant = currentTenant();
        List<DemandLine> demand = demandMapper.selectDemandLines(tenant, start, end);
        List<StoreProduct> received = exportMapper.selectVegReceivedProducts(tenant, start, end);
        // 今天及以后的需求还没发完货，只算到昨天。
        LocalDate yesterday = LocalDate.now(ZONE).minusDays(1);
        Collection<ProductDemand> fulfillment = query.granularity() == ExportGranularity.YEAR || start.isAfter(yesterday)
            ? List.of()
            : fulfillment(tenant, start, end.isAfter(yesterday) ? yesterday : end, stores);

        List<IndicatorExportRow> rows = new ArrayList<>();
        for (Period p : periods) {
            for (Store store : stores) {
                Map<String, Object> values = IndicatorValues.of(indicators.get(key(store.getId(), p.start())));
                DemandMetrics metrics = new DemandMetrics();
                demand.stream().filter(line -> Objects.equals(line.storeId(), store.getId()) && within(line.demandDate(), p))
                    .forEach(metrics::add);
                metrics.putInto(values);
                Set<Long> products = new HashSet<>();
                received.stream().filter(row -> Objects.equals(row.storeId(), store.getId()) && within(row.day(), p))
                    .forEach(row -> products.add(row.productId()));
                values.put("x.vegReceivedSkuCount", products.size());
                values.put("x.demandFulfillmentRate", StoreDemandFulfillment.rate(fulfillment.stream()
                    .filter(row -> Objects.equals(row.storeId(), store.getId()) && within(row.day(), p)).toList()));
                rows.add(new IndicatorExportRow(p.label(), store.getStoreName(), values));
            }
        }
        return rows;
    }

    @Override
    public List<String> dataNotes(IndicatorExportQuery query) {
        return List.of(
            "白条分割损耗按到店当天的盘点计算：到店当天没有盘点的日子分割品记为 0、整片白条计为损耗，损耗率会明显偏高。",
            "需求单未点「确认收货」的白条不计入到店重量。",
            "猪肉退回率中，门店退回仓库的「2斤装猪肉」占大头，请结合实际核对。",
            "需求满足率按需求日统计所有需求产品，到店量与需求单一致，发车日期不限，未到店计 0。单品满足率最高 100%，日值按产品平均，月值按有需求日的未舍入日值平均，只算到昨天。");
    }

    private Collection<ProductDemand> fulfillment(String tenant, LocalDate from, LocalDate to, List<Store> stores) {
        Set<Long> visibleIds = new HashSet<>();
        stores.forEach(store -> visibleIds.add(store.getId()));
        List<FulfillmentDemand> demands = exportMapper.selectFulfillmentDemands(tenant, from, to).stream()
            .filter(row -> visibleIds.contains(row.storeId())).toList();
        List<Long> ids = demands.stream().map(FulfillmentDemand::demandId).toList();
        Map<Long, BigDecimal> arrivals = new HashMap<>();
        for (int fromIndex = 0; fromIndex < ids.size(); fromIndex += ARRIVAL_BATCH_SIZE) {
            int toIndex = Math.min(fromIndex + ARRIVAL_BATCH_SIZE, ids.size());
            arrivals.putAll(arrivedQuantityFiller.resolve(tenant, ids.subList(fromIndex, toIndex)));
        }
        return StoreDemandFulfillment.groupDemands(demands, arrivals);
    }

    private static String key(Long storeId, LocalDate periodStart) {
        return storeId + "@" + periodStart;
    }

    private static boolean within(LocalDate day, Period period) {
        return day != null && !day.isBefore(period.start()) && !day.isAfter(period.end());
    }

    private static String currentTenant() {
        String tenant = TenantHelper.getTenantId();
        return tenant == null || tenant.isEmpty() ? DEFAULT_TENANT : tenant;
    }
}
