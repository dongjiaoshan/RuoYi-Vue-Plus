package org.dromara.djs.warehouse.trace.pub.service.impl;

import cn.hutool.core.lang.Dict;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.service.DictService;
import org.dromara.common.core.service.OssService;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.breed.core.domain.Pig;
import org.dromara.djs.breed.core.domain.vo.PedigreeVo;
import org.dromara.djs.breed.core.mapper.PigMapper;
import org.dromara.djs.breed.core.service.ISowDetailService;
import org.dromara.djs.breed.event.growth.domain.PigGrowth;
import org.dromara.djs.breed.event.growth.mapper.PigGrowthMapper;
import org.dromara.djs.breed.event.slaughter.domain.PigMarketing;
import org.dromara.djs.breed.event.slaughter.mapper.PigMarketingMapper;
import org.dromara.djs.breed.med.domain.Medicine;
import org.dromara.djs.breed.med.mapper.MedicineMapper;
import org.dromara.djs.breed.med.record.domain.MedRecord;
import org.dromara.djs.breed.med.record.mapper.MedRecordMapper;
import org.dromara.djs.common.constant.DictTypeConstants;
import org.dromara.djs.common.store.domain.Store;
import org.dromara.djs.common.store.mapper.StoreMapper;
import org.dromara.djs.plant.crop.domain.CropInfo;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.crop.mapper.CropProductMapper;
import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.mapper.FarmRecordsMapper;
import org.dromara.djs.plant.farm.service.FarmCycleCalculator.Cycle;
import org.dromara.djs.plant.farm.service.FarmCycleService;
import org.dromara.djs.plant.farm.service.FarmLifecycleRecordService;
import org.dromara.djs.plant.organic.domain.CropOrganic;
import org.dromara.djs.plant.organic.domain.PlotOrganic;
import org.dromara.djs.plant.organic.mapper.CropOrganicMapper;
import org.dromara.djs.plant.organic.mapper.PlotOrganicMapper;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.dromara.djs.plant.plot.domain.PlotInfo;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.dromara.djs.plant.zone.domain.PlotZone;
import org.dromara.djs.plant.zone.mapper.PlotZoneMapper;
import org.dromara.djs.warehouse.cross.mapper.PigReceptionMapper;
import org.dromara.djs.warehouse.cross.domain.vo.PigReceptionAgeVo;
import org.dromara.djs.warehouse.pack.domain.ProductProduction;
import org.dromara.djs.warehouse.pack.mapper.ProductProductionMapper;
import org.dromara.djs.warehouse.product.domain.ProductInfo;
import org.dromara.djs.warehouse.product.mapper.ProductInfoMapper;
import org.dromara.djs.warehouse.product.mapper.VegDisplayNameMapper;
import org.dromara.djs.warehouse.trace.domain.TraceCode;
import org.dromara.djs.warehouse.trace.domain.TraceCodeTypeConst;
import org.dromara.djs.warehouse.trace.domain.TraceContentConst;
import org.dromara.djs.warehouse.trace.domain.TraceEvent;
import org.dromara.djs.warehouse.trace.domain.TracePageConfig;
import org.dromara.djs.warehouse.trace.mapper.TraceCodeMapper;
import org.dromara.djs.warehouse.trace.mapper.TraceEventMapper;
import org.dromara.djs.warehouse.trace.mapper.TraceFarmNameMapper;
import org.dromara.djs.warehouse.trace.mapper.TracePageConfigMapper;
import org.dromara.djs.warehouse.trace.pub.domain.vo.PublicTraceVo;
import org.dromara.djs.warehouse.trace.pub.mapper.TraceUserNameMapper;
import org.dromara.djs.warehouse.trace.pub.service.ITracePublicService;
import org.dromara.djs.warehouse.flow.domain.StockFlow;
import org.dromara.djs.warehouse.flow.mapper.StockFlowMapper;
import org.dromara.djs.warehouse.veg.domain.PlantingRecord;
import org.dromara.djs.warehouse.veg.mapper.PlantingRecordMapper;
import org.dromara.djs.warehouse.vegreceive.mapper.VegReceiveMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 公开追溯聚合 Service 实现（TRC-PUB-API-001）。
 *
 * <h3>聚合路径（路径 b：自建主表 + 事件 + 跨域 mapper）</h3>
 * <p>不依赖 admin service（admin {@code getDetail} 按雪花 id，公开端只有 produce_code，
 * 且 admin 详情聚合的 product/store/plot/farm fill 逻辑独立于本端裁剪 VO）。本实现走
 * {@code extends DjsBaseServiceImpl}（{@code baseMapper} = TraceCodeMapper），按 produce_code
 * 查主表 + 事件链 + 按 codeType 跨域分支填充。<b>只读，不调 softDelete</b>。</p>
 *
 * <h3>跨模块只读取数</h3>
 * <p>warehouse pom 已依赖 breed + plant，直接 import 跨域 mapper 内存 JOIN（无跨模块原生 JOIN SQL，
 * 对齐 {@code TraceCodeAdminServiceImpl} 内存 fill 范式）。V1 单条追溯码数据量小，内存聚合足够。</p>
 *
 * <h3>@SaIgnore 无登录态兼容</h3>
 * <ul>
 *   <li>所有查询用 {@link TenantHelper#ignore} 包裹（无登录 → 无 tenant 上下文，
 *       否则 MP 租户拦截器查空；V1 全 '1001'）。</li>
 *   <li>不调 {@code LoginHelper}（无登录上下文）。operatorId → 姓名直查 sys_user.nick_name
 *       （不走翻译注解，避免 @SaIgnore 端翻译上下文缺失）。</li>
 *   <li>图片 ossId → URL 走 {@link OssService#selectUrlByIds}（C 端无登录无法自行反查 oss）。</li>
 * </ul>
 *
 * @author djs
 * @since TRC-PUB-API-001
 */
@Slf4j
@Service
public class TracePublicServiceImpl
    extends org.dromara.djs.common.base.DjsBaseServiceImpl<TraceCodeMapper, TraceCode>
    implements ITracePublicService {

    /** 默认租户（V1 单租户；@SaIgnore 无登录上下文兜底）。 */
    private static final String DEFAULT_TENANT = "1001";

    /** Redis 缓存 key 前缀。 */
    private static final String CACHE_PREFIX = "trace:public:singe-v6:";

    /** 缓存 TTL（~10min）。 */
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    /** 出入库流水的入库方向标识（{@code stock_flow.inout_type}）。 */
    private static final String INOUT_IN = "IN";

    /** 出入库流水的出库方向标识（{@code stock_flow.inout_type}）。 */
    private static final String INOUT_OUT = "OT";

    /** 生产领用出库流水类型（D-0119 靠它反查原材料是从哪个库位领走的）。 */
    private static final String FLOW_TYPE_PROD_PICK_OUT = "prod_pick_out";

    private static final String FLOW_TYPE_VEG_RECEIVE_IN = "veg_receive_in";

    /**
     * 算「采摘」的入库流水类型（D-0119）：毛菜保鲜库入库（采摘即入）+ 果蔬月台收货入库。
     *
     * <p>同地块的入库流水里还有生产退回入库等非采摘入库，一并取最近会把退货时间写成采摘时间，
     * 所以这里用白名单而不是「全部入库减去几种」—— 新增入库类型默认不会冒充采摘。</p>
     */
    private static final Set<String> HARVEST_INBOUND_FLOW_TYPES = Set.of("veg_stock_in", FLOW_TYPE_VEG_RECEIVE_IN);

    /**
     * 猪肉时间轴**只展示**这四个节点（V6 row128，甲方 2026-08-21）：
     * {@code marketing}(出栏) / {@code singe}(屠宰完成) / {@code ship}(冷链运输) / {@code arrival}(到店)。
     *
     * <p>白名单而不是黑名单：以前按黑名单剔（row61 剔白条入库/屠宰/排酸），每加一种新事件都得记得来这里
     * 补一笔，漏了就自己冒到 C 端页面上。改成白名单后，新事件默认不外露，要露必须显式加进来。</p>
     */
    private static final Set<String> PORK_TIMELINE_KEPT = Set.of(
        TraceContentConst.MARKETING, TraceContentConst.SINGE,
        TraceContentConst.SHIP, TraceContentConst.ARRIVAL);

    /**
     * 果蔬农事记录不展示的类型（DENGBO row63）：采摘 / 采摘活动——追溯页只显真实农事工序，采摘另有节点。
     */
    private static final Set<String> VEG_PLOT_RECORD_EXCLUDED =
        Set.of("rotation", "harvest", "harvest_end", "harvest_activity");

    /** 门店现场生码 remark 前缀（{@code TraceServiceImpl.buildOnsiteRemark} 写入）。 */
    private static final String ONSITE_REMARK_PREFIX = "现场生码";

    /** 猪肉产品业态（{@code t_warehouse_product_info.belong_type}）：现场码按部位名反查规格 / 图。 */
    private static final String PORK_BELONG_TYPE = "pork";

    /** 产品启用态（{@code product_status}，字典 sys_normal_disable：0=正常 / 1=停用）。 */
    private static final Integer PRODUCT_STATUS_NORMAL = 0;

    /** 生长记录 / 农事记录入口的默认显示门槛（V6 row134/row135，字典缺项或值非法时兜底）。 */
    private static final int RECORD_SHOW_MIN_DEFAULT = 3;

    private final TraceEventMapper traceEventMapper;
    private final ProductInfoMapper productInfoMapper;
    private final StoreMapper storeMapper;
    private final TraceFarmNameMapper traceFarmNameMapper;
    private final TraceUserNameMapper traceUserNameMapper;
    /** 追溯页配置（V6 row146）：按 codeType 取甲方在 admin 上传的基地介绍图。 */
    private final TracePageConfigMapper tracePageConfigMapper;
    private final OssService ossService;
    /** 单值配置字典读取（生长记录 / 农事记录显示门槛）。 */
    private final DictService dictService;
    // breed
    private final PigMapper pigMapper;
    private final PigGrowthMapper pigGrowthMapper;
    private final PigMarketingMapper pigMarketingMapper;
    private final PigReceptionMapper pigReceptionMapper;
    private final MedRecordMapper medRecordMapper;
    private final MedicineMapper medicineMapper;
    /** 谱系复用 breed 既有反查逻辑（earNo→Pig→queryPedigree），不重写。 */
    private final ISowDetailService sowDetailService;
    // plant
    private final PlotInfoMapper plotInfoMapper;
    private final PlotZoneMapper plotZoneMapper;
    private final FarmRecordsMapper farmRecordsMapper;
    private final FarmCycleService farmCycles;
    private final CropOrganicMapper cropOrganicMapper;
    private final PlotOrganicMapper plotOrganicMapper;
    /** 地块作物史：按 plot_id 查种植明细 + 作物名/图。 */
    private final PlantDetailsMapper plantDetailsMapper;
    private final CropInfoMapper cropInfoMapper;
    private final CropProductMapper cropProductMapper;
    // veg 工序时间轴源（同 warehouse 模块内）
    /** 仓库视角种植记录：种植 / 采摘节点时间源。 */
    private final PlantingRecordMapper plantingRecordMapper;
    /** 发货产品生产记录：产品生产（打包）节点时间 + 果蔬成品实际称重（按 trace_code 关联）。 */
    private final ProductProductionMapper productProductionMapper;
    private final VegDisplayNameMapper vegDisplayNameMapper;
    /** 出入库流水：果蔬「采摘」节点取本地块最近一次采摘入库的时间（D-0119）。 */
    private final StockFlowMapper stockFlowMapper;
    private final VegReceiveMapper vegReceiveMapper;

    public TracePublicServiceImpl(TraceCodeMapper baseMapper,
                                  TraceEventMapper traceEventMapper,
                                  ProductInfoMapper productInfoMapper,
                                  StoreMapper storeMapper,
                                  TraceFarmNameMapper traceFarmNameMapper,
                                  TraceUserNameMapper traceUserNameMapper,
                                  TracePageConfigMapper tracePageConfigMapper,
                                  OssService ossService,
                                  DictService dictService,
                                  PigMapper pigMapper,
                                  PigGrowthMapper pigGrowthMapper,
                                  PigMarketingMapper pigMarketingMapper,
                                  PigReceptionMapper pigReceptionMapper,
                                  MedRecordMapper medRecordMapper,
                                  MedicineMapper medicineMapper,
                                  ISowDetailService sowDetailService,
                                  PlotInfoMapper plotInfoMapper,
                                  PlotZoneMapper plotZoneMapper,
                                  FarmRecordsMapper farmRecordsMapper,
                                  CropOrganicMapper cropOrganicMapper,
                                  PlotOrganicMapper plotOrganicMapper,
                                  PlantDetailsMapper plantDetailsMapper,
                                  CropInfoMapper cropInfoMapper,
                                  PlantingRecordMapper plantingRecordMapper,
                                  ProductProductionMapper productProductionMapper,
                                  VegDisplayNameMapper vegDisplayNameMapper,
                                  StockFlowMapper stockFlowMapper,
                                  FarmCycleService farmCycles,
                                  CropProductMapper cropProductMapper,
                                  VegReceiveMapper vegReceiveMapper) {
        super(baseMapper);
        this.traceEventMapper = traceEventMapper;
        this.productInfoMapper = productInfoMapper;
        this.storeMapper = storeMapper;
        this.traceFarmNameMapper = traceFarmNameMapper;
        this.traceUserNameMapper = traceUserNameMapper;
        this.tracePageConfigMapper = tracePageConfigMapper;
        this.ossService = ossService;
        this.dictService = dictService;
        this.pigMapper = pigMapper;
        this.pigGrowthMapper = pigGrowthMapper;
        this.pigMarketingMapper = pigMarketingMapper;
        this.pigReceptionMapper = pigReceptionMapper;
        this.medRecordMapper = medRecordMapper;
        this.medicineMapper = medicineMapper;
        this.sowDetailService = sowDetailService;
        this.plotInfoMapper = plotInfoMapper;
        this.plotZoneMapper = plotZoneMapper;
        this.farmRecordsMapper = farmRecordsMapper;
        this.cropOrganicMapper = cropOrganicMapper;
        this.plotOrganicMapper = plotOrganicMapper;
        this.plantDetailsMapper = plantDetailsMapper;
        this.cropInfoMapper = cropInfoMapper;
        this.plantingRecordMapper = plantingRecordMapper;
        this.productProductionMapper = productProductionMapper;
        this.vegDisplayNameMapper = vegDisplayNameMapper;
        this.stockFlowMapper = stockFlowMapper;
        this.farmCycles = farmCycles;
        this.cropProductMapper = cropProductMapper;
        this.vegReceiveMapper = vegReceiveMapper;
    }

    @Override
    public PublicTraceVo getByProduceCode(String produceCode) {
        if (StringUtils.isBlank(produceCode)) {
            return null;
        }
        String key = CACHE_PREFIX + produceCode;
        PublicTraceVo cached = readCache(key);
        if (cached != null) {
            return fillRuntimeConfig(cached);
        }
        // @SaIgnore 无登录 → 无 tenant 上下文，全程 ignore 租户拦截（V1 单租户）
        PublicTraceVo vo = TenantHelper.ignore(() -> aggregate(produceCode));
        if (vo != null) {
            writeCache(key, vo);
        }
        return fillRuntimeConfig(vo);
    }

    /**
     * 回填「客户在 admin 随手改、改完要立刻生效」的运行期配置：
     * 生长记录 / 农事记录入口的显示门槛（V6 row134/row135）+ 基地介绍页图片（V6 row146）。
     *
     * <p>放在缓存**外面**：这几项都是甲方在后台点两下就改的开关 / 图片 / 字典名称，改完得立刻见效，
     * 不能被 10 分钟的追溯详情缓存挡住 —— 否则甲方换了图看不到变化，一定会再提一次。</p>
     */
    private PublicTraceVo fillRuntimeConfig(PublicTraceVo vo) {
        if (vo == null) {
            return null;
        }
        vo.setGrowthShowMin(readShowMin(DictTypeConstants.TRACE_GROW_SHOW_MIN));
        vo.setPlotRecordShowMin(readShowMin(DictTypeConstants.TRACE_FARM_SHOW_MIN));
        vo.setBaseIntroImageUrl(resolveBaseIntroImage(vo.getCodeType()));
        fillWorkTypeLabels(vo.getPlotRecords());
        return vo;
    }

    /**
     * 农事类型中文名按字典 {@code djs_farm_work_type} 现取（甲方在后台字典管理改名后 C 端立刻跟着变）。
     * 字典里没有的码不填，H5 回落内置对照表。
     */
    private void fillWorkTypeLabels(List<PublicTraceVo.PlotRecordRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        Map<String, String> labels = readDictLabels(DictTypeConstants.FARM_WORK_TYPE);
        for (PublicTraceVo.PlotRecordRow row : rows) {
            String type = row.getWorkType();
            row.setWorkTypeLabel(type == null ? null : labels.getOrDefault(type,
                FarmLifecycleRecordService.TRANSPLANTING.equals(type) ? "移栽" : null));
        }
    }

    /** 字典 value → label；租户线同 {@link #readShowMin}（必须 dynamic，不能 ignore）。 */
    private Map<String, String> readDictLabels(String dictType) {
        List<org.dromara.common.core.domain.dto.DictDataDTO> items =
            TenantHelper.dynamic(DEFAULT_TENANT, () -> dictService.getDictData(dictType));
        if (items == null || items.isEmpty()) {
            return Collections.emptyMap();
        }
        return items.stream()
            .filter(d -> StringUtils.isNotBlank(d.getDictValue()) && StringUtils.isNotBlank(d.getDictLabel()))
            .collect(Collectors.toMap(
                org.dromara.common.core.domain.dto.DictDataDTO::getDictValue,
                org.dromara.common.core.domain.dto.DictDataDTO::getDictLabel,
                (a, b) -> a));
    }

    /**
     * 取该业态的基地介绍页图片 URL（admin「追溯码配置管理」上传，V6 row146）。
     *
     * <p>{@code gift} 映射到 veg 那行配置：H5 对非 pork 一律按果蔬渲染，基地介绍页也就是果蔬那张，
     * 给 gift 单开第三行只会让甲方困惑「这行是干嘛的」。</p>
     *
     * @param codeType 追溯码类型（pork / veg / gift）
     * @return 图片可访问 URL；未配置 / 配置行缺失 → null（H5 回落内置版式）
     */
    private String resolveBaseIntroImage(String codeType) {
        if (StringUtils.isBlank(codeType)) {
            return null;
        }
        String key = TraceCodeTypeConst.PORK.equals(codeType) ? TraceCodeTypeConst.PORK : TraceCodeTypeConst.VEG;
        TracePageConfig cfg = TenantHelper.ignore(() -> tracePageConfigMapper.selectOne(
            new LambdaQueryWrapper<TracePageConfig>()
                .eq(TracePageConfig::getCodeType, key)
                .last("limit 1")));
        return cfg == null ? null : resolveOssUrl(cfg.getBaseIntroImageOssId());
    }

    /**
     * 读单值配置字典里的门槛数字；字典缺项 / 空 / 非数字 / 小于 1 一律回落
     * {@link #RECORD_SHOW_MIN_DEFAULT}（3）——公开端不能因为字典被人改坏就 500。
     *
     * <p>下限取 1 而不是 0：门槛填 0 时 {@code size() >= 0} 恒真，一条记录都没有的猪也会渲染出
     * 「生长记录：0 次」——正是 row134 报上来的那个现象。「有多少条记录后才显示」这句话里，
     * 0 本身就不是个有意义的取值，所以按填错处理、回落默认值，而不是照单全收。</p>
     */
    private int readShowMin(String dictType) {
        // 必须 dynamic(DEFAULT_TENANT) 而不是 ignore()：TenantSpringCacheManager 见到「忽略租户线」
        // 会把 Spring Cache 名解析成**不带前缀**的 `sys_dict`，而 admin 字典管理保存时
        // @CachePut 写的是带前缀的 `1001:sys_dict` —— 两个 RMap 互不相干，且 `sys_dict` 没配 TTL、
        // 连 _post-init.sh 的 `*:sys_dict` 通配也扫不到。用 ignore() 的后果是：
        // 甲方在后台把门槛改成 20，公开追溯页永远还读着旧值，直到有人手工 HDEL。
        List<org.dromara.common.core.domain.dto.DictDataDTO> items =
            TenantHelper.dynamic(DEFAULT_TENANT, () -> dictService.getDictData(dictType));
        if (items == null || items.isEmpty()) {
            return RECORD_SHOW_MIN_DEFAULT;
        }
        String raw = items.get(0).getDictValue();
        if (StringUtils.isBlank(raw)) {
            return RECORD_SHOW_MIN_DEFAULT;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            return v < 1 ? RECORD_SHOW_MIN_DEFAULT : v;
        } catch (NumberFormatException e) {
            log.warn("[trace] 字典 {} 的值 '{}' 不是数字，按默认 {} 处理", dictType, raw, RECORD_SHOW_MIN_DEFAULT);
            return RECORD_SHOW_MIN_DEFAULT;
        }
    }

    /**
     * 读 Redis 缓存（protected：{@code RedisUtils} 静态字段在单测无 Spring 环境会 clinit 失败，
     * 抽出便于单测覆盖；生产走 {@link RedisUtils#getCacheObject}）。
     */
    protected PublicTraceVo readCache(String key) {
        return RedisUtils.getCacheObject(key);
    }

    /**
     * 写 Redis 缓存 ~10min（protected，同 {@link #readCache} 缘由）。
     */
    protected void writeCache(String key, PublicTraceVo vo) {
        RedisUtils.setCacheObject(key, vo, CACHE_TTL);
    }

    // ============================ 聚合主流程 ============================

    private PublicTraceVo aggregate(String produceCode) {
        TraceCode code = baseMapper.selectOne(
            new LambdaQueryWrapper<TraceCode>().eq(TraceCode::getProduceCode, produceCode));
        if (code == null) {
            return null;
        }
        PublicTraceVo vo = new PublicTraceVo();
        vo.setCodeType(code.getCodeType());
        vo.setProduct(buildProduct(code));

        List<PublicTraceVo.TimelineNode> timeline = buildTimeline(produceCode);
        vo.setTimeline(timeline);

        String type = code.getCodeType();
        if (TraceCodeTypeConst.PORK.equals(type)) {
            fillPork(vo, code, timeline);
        } else if (TraceCodeTypeConst.VEG.equals(type)) {
            fillVeg(vo, code, timeline);
        } else if (TraceCodeTypeConst.GIFT.equals(type)) {
            fillGift(vo, code);
        }
        return vo;
    }

    // ============================ 通用块 ============================

    private PublicTraceVo.ProductBlock buildProduct(TraceCode code) {
        PublicTraceVo.ProductBlock block = new PublicTraceVo.ProductBlock();
        block.setProduceCode(code.getProduceCode());
        // 生产编号基线取门店现场打包落的 production_code（这类码没有 product_production 记录）；
        // 仓库码走下面 fillPork/fillVeg 用 product_production.produce_no 覆盖。与 admin 补打列表同口径。
        block.setProduceNo(code.getProductionCode());
        // 打包日期 V1 无独立列，用追溯码生成时间兜底（推断字段，见 _open-issues）
        block.setPackDate(code.getCreateTime());
        if (code.getProductId() != null) {
            ProductInfo p = productInfoMapper.selectById(code.getProductId());
            if (p != null) {
                // 展示名用生码时定格的 trace_display_name（DENGBO-R16：果蔬按有机证书取名/别名，与 admin 追溯列表一致）；
                // 旧码无定格值时回落产品当前名，绝不显空。
                block.setName(StringUtils.isNotBlank(code.getTraceDisplayName())
                    ? code.getTraceDisplayName() : p.getProductName());
                block.setSpec(p.getProductSpec());
                // 净重默认用规格兜底；veg 分支会用打包实际称重覆盖（见 fillVeg）
                block.setWeight(p.getProductSpec());
                block.setDescription(p.getProductDesc());
                // 图优先产品配置缩略图 product_thumb，缺失才用原图 product_img（参「产品双图片字段坑」）
                String imgOssId = StringUtils.isNotBlank(p.getProductThumb())
                    ? p.getProductThumb() : p.getProductImg();
                block.setImageUrl(resolveOssUrl(imgOssId));
            }
        }
        return block;
    }

    private List<PublicTraceVo.TimelineNode> buildTimeline(String produceCode) {
        List<TraceEvent> events = traceEventMapper.selectList(
            new LambdaQueryWrapper<TraceEvent>()
                .eq(TraceEvent::getProduceCode, produceCode)
                .orderByDesc(TraceEvent::getTraceTime)
                .orderByDesc(TraceEvent::getId));
        if (events.isEmpty()) {
            return new ArrayList<>();
        }
        Map<Long, String> nameMap = resolveOperatorNames(
            events.stream().map(TraceEvent::getOperatorId).filter(Objects::nonNull).distinct().toList());
        List<PublicTraceVo.TimelineNode> nodes = new ArrayList<>(events.size());
        for (TraceEvent e : events) {
            PublicTraceVo.TimelineNode node = new PublicTraceVo.TimelineNode();
            node.setTraceContent(e.getTraceContent());
            node.setTraceTime(e.getTraceTime());
            node.setOperatorName(e.getOperatorId() == null ? null : nameMap.get(e.getOperatorId()));
            node.setWeight(parseEventWeight(e.getEventData()));
            nodes.add(node);
        }
        return nodes;
    }

    /**
     * 解析 {@code trace_event.event_data} JSON 里的 {@code weight}（追溯时间轴每节点重量）。
     * event_data 为空 / 非合法 JSON / 无 weight → null（容错不抛，缺重量时节点照常展示）。
     */
    private String parseEventWeight(String eventData) {
        if (StringUtils.isBlank(eventData)) {
            return null;
        }
        try {
            Dict map = JsonUtils.parseMap(eventData);
            if (map == null) {
                return null;
            }
            String weight = map.getStr("weight");
            return StringUtils.isBlank(weight) ? null : weight;
        } catch (Exception ex) {
            log.warn("[trace-public] event_data 解析重量失败 eventData={}: {}", eventData, ex.getMessage());
            return null;
        }
    }

    // ============================ pork 分支 ============================

    private void fillPork(PublicTraceVo vo, TraceCode code, List<PublicTraceVo.TimelineNode> timeline) {
        // row48：重量改取肉品打包实际称重（product_production.product_weight，kg）按克展示、去掉规格「/份」
        //（如规格 700g/份、实际打包 0.500kg → 展示「重量：500g」）；无打包记录则保留 buildProduct 的规格兜底。
        ProductProduction pack = findPackProduction(code.getProduceCode());
        if (pack != null && vo.getProduct() != null) {
            if (pack.getProductWeight() != null) {
                vo.getProduct().setWeight(toGramStr(pack.getProductWeight()));
            }
            if (StringUtils.isNotBlank(pack.getProduceNo())) {
                vo.getProduct().setProduceNo(pack.getProduceNo());
            }
        }
        fillOnsiteProduct(vo.getProduct(), code);

        String earNo = code.getPigEarNo();
        // 农场名（trace_code.farm_id 走 sys_farm，复用 admin farm-name mapper）
        String farmName = resolveFarmName(code.getFarmId());

        PublicTraceVo.PigBlock pigBlock = new PublicTraceVo.PigBlock();
        pigBlock.setEarNo(earNo);
        pigBlock.setFarmName(farmName);
        // 出栏日期：Pig 无列，用 timeline 的 marketing 节点时间兜底（推断字段）
        pigBlock.setMarketDate(findEventTime(timeline, TraceContentConst.MARKETING));

        LocalDate birthDate = null;
        if (StringUtils.isNotBlank(earNo)) {
            Pig pig = pigMapper.selectOne(
                new LambdaQueryWrapper<Pig>().eq(Pig::getEarNo, earNo).last("limit 1"));
            if (pig != null) {
                birthDate = pig.getBirthDate();
                pigBlock.setSex(pig.getPigSex());
                pigBlock.setBreed(pig.getPigBreedCode());
                pigBlock.setBirthDate(birthDate);
                // 出生重：Pig.birth_weight；出栏重：t_farm_pig_marketing.out_weight（按 pig_id 取最近一条）
                pigBlock.setBirthWeight(toStr(pig.getBirthWeight()));
                PigMarketing marketing = pigMarketingMapper.selectOne(
                    new LambdaQueryWrapper<PigMarketing>()
                        .eq(PigMarketing::getPigId, pig.getId())
                        .orderByDesc(PigMarketing::getMarketingDate)
                        .orderByDesc(PigMarketing::getId)
                        .last("limit 1"));
                if (marketing != null) {
                    pigBlock.setMarketWeight(toStr(marketing.getOutWeight()));
                    if (pigBlock.getMarketDate() == null) {
                        pigBlock.setMarketDate(marketing.getMarketingDate());
                    }
                }
                // 生长记录倒序（最新在前）+ 栋舍名（barnName 用生长记录冗余兜底）
                List<PigGrowth> growths = pigGrowthMapper.selectList(
                    new LambdaQueryWrapper<PigGrowth>()
                        .eq(PigGrowth::getPigId, pig.getId())
                        .orderByDesc(PigGrowth::getMeasureDate)
                        .orderByDesc(PigGrowth::getId));
                vo.setGrowthRecords(toGrowthRows(growths, birthDate));
                growths.stream()
                    .map(PigGrowth::getBarnName).filter(StringUtils::isNotBlank)
                    .findFirst().ifPresent(pigBlock::setBarnName);
                // 体重 / 照片：取最新一条生长记录（倒序后首条）的 weight / 首图（Pig 实体无体重列）
                if (!growths.isEmpty()) {
                    PigGrowth latest = growths.get(0);
                    pigBlock.setWeight(toStr(latest.getWeight()));
                    pigBlock.setPhotoUrl(resolveOssUrl(latest.getPhotoOssIds()));
                }
                // 谱系：复用 breed queryPedigree（本猪 father_ear/mother_ear 反查父母 Pig）
                vo.setPedigree(buildPedigree(pig.getId()));
            } else {
                vo.setGrowthRecords(new ArrayList<>());
            }
            // 用药 / 疫苗保健（按耳号，MedRecord drug_type=1/3 是按猪只）
            vo.setMedications(toMedicationRows(earNo, birthDate));
        } else {
            vo.setGrowthRecords(new ArrayList<>());
            vo.setMedications(new ArrayList<>());
        }
        LocalDateTime marketDt = pigBlock.getMarketDate();
        if (StringUtils.isNotBlank(earNo) && marketDt != null) {
            ZoneId zone = ZoneId.of("Asia/Shanghai");
            PigReceptionAgeVo reception = pigReceptionMapper.selectReceptionAge(earNo,
                Date.from(marketDt.atZone(zone).toInstant()));
            if (reception != null) {
                // 出生日与接收日均绑定这次出栏的 pig_id，耳号复用时不会串生命周期。
                pigBlock.setBirthDate(reception.getBirthDate());
                pigBlock.setAgeDays(reception.getAgeDays());
                if (reception.getReceiveTime() != null) {
                    pigBlock.setReceiveDate(reception.getReceiveTime().toInstant().atZone(zone).toLocalDateTime());
                }
            }
        }
        vo.setPig(pigBlock);

        // 检疫信息：V1 数据源缺口（无检疫表/字段），返 null（见 _open-issues）
        vo.setQuarantine(null);

        // row128：时间轴只留四节点（出栏 / 屠宰完成 / 冷链运输 / 到店）
        remodelPorkTimeline(timeline);

        // 门店（pork/veg 共用 fillStore）
        fillStore(vo, code);
    }

    /**
     * 猪肉追溯时间轴重构（V6 row128）：只留 出栏 → 屠宰完成 → 冷链运输 → 到店 四个节点。
     *
     * <p>甲方 2026-08-21 收窄口径，覆盖此前两次：row61 的 7 节点（含白条领用 / 白条分割 / 产品生产）、
     * 以及 row111「排酸时长够就显示排酸节点」——这两条都不再生效。排酸时长本身仍按 row111 存在
     * {@code trace_code.acid_remove_minutes} 上（甲方要的是「新增一个字段」），只是不再进 C 端时间轴。</p>
     *
     * <p>按 {@code trace_time} 倒序（最新在上，对齐原型「由下至上：出栏→到店」）。</p>
     */
    private void remodelPorkTimeline(List<PublicTraceVo.TimelineNode> timeline) {
        if (timeline == null) {
            return;
        }
        timeline.removeIf(n -> !PORK_TIMELINE_KEPT.contains(n.getTraceContent()));
        // 历史半扇逐次入库会留下多个 singe；整猪节点沿用生码回填的首次入库时刻。
        // 仅归并屠宰节点，运输/到店等真实分批事件及原始流水均保留。
        PublicTraceVo.TimelineNode singe = timeline.stream()
            .filter(n -> TraceContentConst.SINGE.equals(n.getTraceContent()))
            .min(Comparator.comparing(PublicTraceVo.TimelineNode::getTraceTime,
                Comparator.nullsLast(Comparator.naturalOrder())))
            .orElse(null);
        timeline.removeIf(n -> TraceContentConst.SINGE.equals(n.getTraceContent()) && n != singe);
        timeline.sort(Comparator.comparing(PublicTraceVo.TimelineNode::getTraceTime,
            Comparator.nullsLast(Comparator.reverseOrder())));
    }

    private List<PublicTraceVo.GrowthRow> toGrowthRows(List<PigGrowth> growths, LocalDate birthDate) {
        if (growths.isEmpty()) {
            return new ArrayList<>();
        }
        // 操作人 id → 姓名（批量，复用 timeline 同款直查；@SaIgnore 不走翻译注解）
        Map<Long, String> nameMap = resolveOperatorNames(
            growths.stream().map(PigGrowth::getOperatorId).filter(Objects::nonNull).distinct().toList());
        List<PublicTraceVo.GrowthRow> rows = new ArrayList<>(growths.size());
        for (PigGrowth g : growths) {
            PublicTraceVo.GrowthRow row = new PublicTraceVo.GrowthRow();
            row.setDate(g.getMeasureDate());
            row.setAgeDays(calcAgeDays(birthDate, g.getMeasureDate()));
            row.setWeight(toStr(g.getWeight()));
            row.setBackfat(toStr(g.getBackfatThickness()));
            row.setOperatorName(g.getOperatorId() == null ? null : nameMap.get(g.getOperatorId()));
            // 照片 ossId → 可访问 URL（首图；C 端无登录无法自行反查 oss）
            row.setPhotoUrl(resolveOssUrl(g.getPhotoOssIds()));
            rows.add(row);
        }
        return rows;
    }

    private List<PublicTraceVo.MedicationRow> toMedicationRows(String earNo, LocalDate birthDate) {
        List<MedRecord> records = medRecordMapper.selectList(
            new LambdaQueryWrapper<MedRecord>()
                .eq(MedRecord::getEarNo, earNo)
                .orderByAsc(MedRecord::getUseDate));
        if (records.isEmpty()) {
            return new ArrayList<>();
        }
        // 药品名优先用冗余列，缺失才反查 Medicine
        List<Long> needIds = records.stream()
            .filter(r -> StringUtils.isBlank(r.getMedicineName()) && r.getMedicineId() != null)
            .map(MedRecord::getMedicineId).distinct().toList();
        Map<Long, String> medNames = needIds.isEmpty() ? Collections.emptyMap()
            : medicineMapper.selectByIds(needIds).stream()
                .collect(Collectors.toMap(Medicine::getId, Medicine::getMedicineName, (a, b) -> a));
        // 操作人姓名优先用 MedRecord 冗余列，缺失才按 operatorId 直查
        List<Long> opIds = records.stream()
            .filter(r -> StringUtils.isBlank(r.getOperatorName()) && r.getOperatorId() != null)
            .map(MedRecord::getOperatorId).distinct().toList();
        Map<Long, String> opNames = opIds.isEmpty() ? Collections.emptyMap()
            : resolveOperatorNames(opIds);
        List<PublicTraceVo.MedicationRow> rows = new ArrayList<>(records.size());
        for (MedRecord r : records) {
            PublicTraceVo.MedicationRow row = new PublicTraceVo.MedicationRow();
            row.setDate(r.getUseDate());
            row.setAgeDays(calcAgeDays(birthDate, r.getUseDate() == null ? null : r.getUseDate().toLocalDate()));
            String name = StringUtils.isNotBlank(r.getMedicineName())
                ? r.getMedicineName()
                : (r.getMedicineId() == null ? null : medNames.get(r.getMedicineId()));
            row.setName(name);
            row.setType(r.getMedicineType());
            row.setReason(r.getMedicineReason());
            row.setOperatorName(StringUtils.isNotBlank(r.getOperatorName())
                ? r.getOperatorName()
                : (r.getOperatorId() == null ? null : opNames.get(r.getOperatorId())));
            rows.add(row);
        }
        return rows;
    }

    /**
     * 谱系块：复用 breed {@code ISowDetailService#queryPedigree}（本猪 id 反查父母 Pig 的品种/日龄/胎次）。
     * 父母耳号全空（PedigreeVo 关键字段全 null）→ 返 null，前端整块隐藏，不显空卡。
     */
    private PublicTraceVo.PedigreeBlock buildPedigree(Long pigId) {
        PedigreeVo p = sowDetailService.queryPedigree(pigId);
        if (p == null
            || (StringUtils.isBlank(p.getSireEarNo()) && StringUtils.isBlank(p.getDamEarNo()))) {
            return null;
        }
        PublicTraceVo.PedigreeBlock block = new PublicTraceVo.PedigreeBlock();
        block.setSireEarNo(p.getSireEarNo());
        block.setSireBreed(p.getSireBreed());
        block.setSireAgeDays(trueParentAge(p.getSirePigId(), p.getSireAgeDays()));
        block.setDamEarNo(p.getDamEarNo());
        block.setDamBreed(p.getDamBreed());
        block.setDamAgeDays(trueParentAge(p.getDamPigId(), p.getDamAgeDays()));
        block.setDamParity(p.getDamParity());
        return block;
    }

    /** 公开追溯不把引种时长当成父母日龄；出生日期未知时保留空值。 */
    private Integer trueParentAge(Long pigId, Integer ageDays) {
        if (pigId == null) {
            return null;
        }
        Pig parent = pigMapper.selectById(pigId);
        return parent == null || parent.getBirthDate() == null ? null : ageDays;
    }

    // ============================ veg 分支 ============================

    private void fillVeg(PublicTraceVo vo, TraceCode code, List<PublicTraceVo.TimelineNode> timeline) {
        // 作物：trace_code 无 crop_id，name 用产品名兜底；variety 无关联返 null
        PublicTraceVo.CropBlock cropBlock = new PublicTraceVo.CropBlock();
        if (vo.getProduct() != null) {
            cropBlock.setName(vo.getProduct().getName());
        }
        vo.setCrop(cropBlock);

        // 产品块补 果蔬专属字段：生长天数 / 采摘日期（trace_code 直接有；地块名见下方 plot 分支）
        if (vo.getProduct() != null) {
            vo.getProduct().setGrowthDays(code.getPlantDays());
            vo.getProduct().setHarvestDate(code.getHarvestDate());
        }

        // ② 重量改取打包实际称重：本追溯码对应的发货生产记录（trace_code 关联）product_weight；缺则保留规格兜底
        //    同一条生产记录还提供「生产编号」produce_no（C 端产品信息块展示）
        ProductProduction pack = findPackProduction(code.getProduceCode());
        if (pack != null && vo.getProduct() != null) {
            if (pack.getProductWeight() != null) {
                vo.getProduct().setWeight(toStr(pack.getProductWeight()));
            }
            if (StringUtils.isNotBlank(pack.getProduceNo())) {
                vo.getProduct().setProduceNo(pack.getProduceNo());
            }
        }

        // 采摘入库流水同时给出时间轴节点和认定本茬所用的作物与日期。
        Date packTime = packTime(pack);
        StockFlow harvestFlow = pack == null ? null
            : resolveHarvestInbound(pack.getMaterialId(), code.getPlotId(), packTime);
        LocalDateTime harvestInbound = harvestFlow == null ? null : toLocalDateTime(harvestFlow.getFlowDate());
        LocalDate batchDate = resolveBatchDate(code, harvestInbound, packTime);
        String tenantId = StringUtils.isBlank(code.getTenantId()) ? DEFAULT_TENANT : code.getTenantId();
        List<Long> cropIds = harvestFlow == null ? List.of()
            : findHarvestCropIds(harvestFlow, pack.getMaterialId(), tenantId);
        if (cropIds.isEmpty() && harvestInbound == null) {
            cropIds = findOutsourceSourceCropIds(pack, code.getPlotId(), packTime);
        }
        PlantingRecord planting = findPlantingRecord(code.getPlotId(), code.getProductId(), batchDate, cropIds);
        Cycle cycle = farmCycles.findForHarvestBatch(tenantId, code.getPlotId(), cropIds, batchDate);
        VegCropDates cropDates = resolveVegCropDates(code, planting, batchDate, cycle);

        // 地块 + 片区
        if (code.getPlotId() != null) {
            PlotInfo plot = plotInfoMapper.selectById(code.getPlotId());
            if (plot != null) {
                PublicTraceVo.PlotBlock plotBlock = new PublicTraceVo.PlotBlock();
                plotBlock.setPlotName(plot.getPlotCode());
                plotBlock.setArea(toStr(plot.getPlotArea()));
                if (plot.getZoneId() != null) {
                    PlotZone zone = plotZoneMapper.selectById(plot.getZoneId());
                    if (zone != null) {
                        plotBlock.setZoneName(zone.getZoneName());
                        // ③ 所属大区（片区 zone_belong）
                        plotBlock.setZoneBelong(zone.getZoneBelong());
                    }
                }
                vo.setPlot(plotBlock);
                // 产品块冗余地块名（原型产品信息块展示地块编号/名）
                if (vo.getProduct() != null) {
                    vo.getProduct().setPlotName(plot.getPlotCode());
                }
            }
            vo.setPlotRecords(toPlotRecordRows(findVegFarmRecords(
                code.getPlotId(), tenantId, planting, batchDate, cropIds, cycle, cropDates.recordStart())));
            // 该地块历史种植作物（与农事记录并存）
            vo.setPlotCropHistory(buildPlotCropHistory(code.getPlotId()));
        } else {
            vo.setPlotRecords(new ArrayList<>());
            vo.setPlotCropHistory(new ArrayList<>());
        }

        appendVegProcessNodes(timeline, code, pack, planting, harvestInbound, cropDates, cycle);

        // 有机证书（作物认证 + 地块认证，图 ossId 解析 url）
        vo.setOrganicCerts(buildOrganicCerts(code));

        // 销售门店（veg 也挂 store_id；与 pork 共用 fillStore，原型果蔬主页含「销售信息」块）
        fillStore(vo, code);
    }

    /**
     * 本追溯码对应的发货生产记录（{@code t_warehouse_product_production.trace_code = produceCode}）。
     * 打包入库时 {@code TraceService.genCode} 回填 trace_code，故一条 veg 追溯码唯一对应一条生产记录。
     * 提供打包工序的实际称重（{@code product_weight}）与打包时间（{@code produce_time/produce_date}）。
     * 无（历史数据或未打包）→ null，调用方各自兜底。
     */
    private ProductProduction findPackProduction(String produceCode) {
        if (StringUtils.isBlank(produceCode)) {
            return null;
        }
        return productProductionMapper.selectOne(
            new LambdaQueryWrapper<ProductProduction>()
                .eq(ProductProduction::getTraceCode, produceCode)
                .orderByDesc(ProductProduction::getId)
                .last("limit 1"));
    }

    /**
     * 门店现场生码的产品信息块回填（顾客扫码页「产品信息」不再只剩一行生产编号）。
     *
     * <p>门店现场生码「纯生码不联动库存」：{@code genPorkOnsiteCode} 不查产品主数据，
     * {@code trace_code.product_id} 恒 NULL、也不建 {@code product_production}，于是
     * {@link #buildProduct} 整块跳过——C 端只剩生产编号，商品名称 / 规格 / 重量 / 产品图全空白。
     * 部位与实际称重其实已落在 {@code remark}「现场生码 部位=X 重量=Ykg」，这里按同一口径解析回填，
     * 与 admin 追溯码管理列表的 {@code fillOnsiteDerivedFields} 保持一致（同一张码两端展示不打架）。</p>
     *
     * <p>规格 / 描述 / 产品图按回填出的部位名反查 {@code belong_type='pork'} 产品主数据；
     * 部位字典兜底的老码名字对不上产品时留空不造假。仅补空字段，不覆盖已有值。</p>
     */
    private void fillOnsiteProduct(PublicTraceVo.ProductBlock block, TraceCode code) {
        String remark = code.getRemark();
        if (block == null || remark == null || !remark.startsWith(ONSITE_REMARK_PREFIX)) {
            return;
        }
        if (StringUtils.isBlank(block.getName())) {
            block.setName(parseOnsiteCutPart(remark));
        }
        if (StringUtils.isBlank(block.getWeight())) {
            block.setWeight(toGramStr(parseOnsiteWeightKg(remark)));
        }
        if (StringUtils.isBlank(block.getName())) {
            return;
        }
        // 同名多条时优先启用中的（product_status=0）：停用产品的规格 / 图不该顶掉在用的那条。
        // 软删由 ProductInfo 的 @TableLogic 自动排除，不需显式条件。
        ProductInfo p = productInfoMapper.selectOne(
            new LambdaQueryWrapper<ProductInfo>()
                .eq(ProductInfo::getBelongType, PORK_BELONG_TYPE)
                .eq(ProductInfo::getProductName, block.getName())
                .eq(ProductInfo::getProductStatus, PRODUCT_STATUS_NORMAL)
                .orderByAsc(ProductInfo::getId)
                .last("limit 1"));
        if (p == null) {
            return;
        }
        if (StringUtils.isBlank(block.getSpec())) {
            block.setSpec(p.getProductSpec());
        }
        if (StringUtils.isBlank(block.getDescription())) {
            block.setDescription(p.getProductDesc());
        }
        if (StringUtils.isBlank(block.getImageUrl())) {
            // 图优先产品配置缩略图 product_thumb，缺失才用原图 product_img（同 buildProduct 口径）
            block.setImageUrl(resolveOssUrl(StringUtils.isNotBlank(p.getProductThumb())
                ? p.getProductThumb() : p.getProductImg()));
        }
    }

    /** 现场生码 remark 里的部位名（「部位=X」，截到「重量=」前）；无则 null。 */
    private String parseOnsiteCutPart(String remark) {
        int pi = remark.indexOf("部位=");
        if (pi < 0) {
            return null;
        }
        int wi = remark.indexOf("重量=", pi);
        String part = (wi > pi ? remark.substring(pi + 3, wi) : remark.substring(pi + 3)).trim();
        return part.isEmpty() ? null : part;
    }

    /** 现场生码 remark 里的实际称重 kg（「重量=Ykg」，剥非数字字符）；无 / 非法 → null。 */
    private BigDecimal parseOnsiteWeightKg(String remark) {
        int wi = remark.indexOf("重量=");
        if (wi < 0) {
            return null;
        }
        String num = remark.substring(wi + 3).replaceAll("[^0-9.]", "");
        if (num.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(num);
        } catch (NumberFormatException e) {
            log.warn("[trace-public] 现场生码 remark 重量解析失败 remark={}", remark);
            return null;
        }
    }

    /**
     * 果蔬工序时间轴：种植（或播种及移栽）、采摘、产品生产、冷链发货、到店。
     *
     * <p>来源（按节点）：</p>
     * <ul>
     *   <li>种植（sowing）：取本茬种植日，同日录入时保留种植明细 {@code plant_details.create_time} 的时分秒；
     *       其余显示种植日零点，移栽茬取本茬播种和移栽日期。
     *       无法认定本茬时按仓库种植记录或追溯码数据补种植日。</li>
     *   <li>采摘（harvest）：该产品原材料在<b>生产领用那一刻所在库位</b>上最近一次<b>采摘入库</b>的流水日期
     *       {@code stock_flow.flow_date}（见 {@link #resolveHarvestInbound}）；无入库流水才退化回
     *       种植记录 {@code planting_record.data_date}，再无则退化采摘日
     *       （{@code trace_code.havest_date} / 种植记录 {@code harvest_date}，DATE）0 点。</li>
     *   <li>产品生产（pack）：发货生产记录 {@code product_production.produce_time}（无则 {@code produce_date}），
     *       即果蔬在仓库打包的时间。</li>
     *   <li>冷链发货（ship）/ 到店（arrival）：{@code trace_event} 基础节点（发货月台确认发货 / 门店确认到店）。</li>
     * </ul>
     *
     * <p><b>去掉</b>：{@code in_stock}(入库)——产品生产改用打包节点，不再另显入库；不再补 {@code veg_handle}(毛菜处理)。
     * 某节点时间无源 → 不造该节点（不显空节点）。合成节点 operatorName 为 null（上游表无统一记录人映射）。
     * 按 {@code trace_time} 倒序（最新在上，对齐原型「由下至上：种植→到店」）。</p>
     */
    private void appendVegProcessNodes(List<PublicTraceVo.TimelineNode> timeline,
                                       TraceCode code, ProductProduction pack,
                                       PlantingRecord planting, LocalDateTime harvestInbound,
                                       VegCropDates cropDates, Cycle cycle) {
        if (timeline == null) {
            return;
        }
        // 去掉基础 in_stock 事件节点：产品生产改用下方打包节点，不再另显入库
        timeline.removeIf(n -> TraceContentConst.IN_STOCK.equals(n.getTraceContent()));

        // 邓博 row19：种植 / 采摘节点写班组名（非人员名）；取仓库种植记录的 team_name，无则 null。
        String teamName = planting != null ? planting.getTeamName() : null;

        // 采摘：取该产品原材料在「生产领用那一刻所在库位」上、本地块最近一次采摘入库的流水日期（D-0119）。
        // 兜底源 planting_record.data_date 记的是「该地块那批开始采摘」落库的时刻，一批只写一次整批共用，
        // 同一地块后续每批都顶着首批那天，越往后越不准（staging 实测 A-A4东-0-001 紫线茄：
        // data_date 2026-08-03，而 9/15 打包那批的真实采摘入库是 2026-09-13）。入库流水一次采摘一条，才跟得上。
        LocalDate harvestDate = code.getHarvestDate() != null
            ? code.getHarvestDate()
            : (planting != null ? toLocalDate(planting.getHarvestDate()) : null);
        Date packTime = packTime(pack);
        LocalDateTime harvestTime = harvestInbound;
        if (harvestTime == null) {
            harvestTime = planting != null ? toLocalDateTime(planting.getDataDate()) : null;
        }
        if (harvestTime == null) {
            harvestTime = atDayStart(harvestDate);
        }

        if (cropDates.sowDate() != null) {
            addProcessNode(timeline, TraceContentConst.TRANSPLANTING, atDayStart(cropDates.transplantDate()), teamName);
            addProcessNode(timeline, TraceContentConst.SEED_SOW, atDayStart(cropDates.sowDate()), teamName);
        } else {
            LocalDate plantingDate = cropDates.plantingDate();
            LocalDateTime plantingTime = cycle == null
                ? resolvePlantRecordTime(code.getPlotId(), plantingDate)
                : toLocalDateTime(cycle.detail().getCreateTime());
            if (plantingTime == null
                || (cycle != null && !plantingTime.toLocalDate().equals(plantingDate))
                || (harvestTime != null && plantingTime.isAfter(harvestTime))) {
                plantingTime = atDayStart(plantingDate);
            }
            addProcessNode(timeline, TraceContentConst.SOWING, plantingTime, teamName);
        }
        addProcessNode(timeline, TraceContentConst.HARVEST, harvestTime, teamName);

        // 产品生产（打包）—— 与采摘节点的上界用同一个 packTime，两处不各算一遍
        if (pack != null) {
            addProcessNode(timeline, TraceContentConst.PACK, toLocalDateTime(packTime));
        }

        // 按时间倒序（null 时间排末尾，最新在上，对齐「由下至上：种植→到店」）
        timeline.sort(Comparator.comparing(PublicTraceVo.TimelineNode::getTraceTime,
            Comparator.nullsLast(Comparator.reverseOrder())));
    }

    /**
     * 追溯作物当次种植日：仓库种植记录 plant_date；缺则取该地块同作物、开工日 ≤ 本批锚点的最近一条种植明细开工日；
     * 再缺用追溯码 采摘日 − 生长天数 推算；都没有返 null。
     * 保留时间轴「种植」节点取日，供没有可识别茬的农事记录按日期回退。
     */
    private LocalDate resolveSowDate(TraceCode code, PlantingRecord planting, LocalDate batchDate) {
        LocalDate sowDate = planting != null ? toLocalDate(planting.getPlantDate()) : null;
        if (sowDate == null && planting != null && planting.getCropId() != null) {
            PlantDetails detail = plantDetailsMapper.selectOne(
                new LambdaQueryWrapper<PlantDetails>()
                    .eq(PlantDetails::getPlotId, planting.getPlotId())
                    .eq(PlantDetails::getCropId, planting.getCropId())
                    .isNotNull(PlantDetails::getBeginActualdate)
                    .le(batchDate != null, PlantDetails::getBeginActualdate, batchDate)
                    .orderByDesc(PlantDetails::getBeginActualdate)
                    .orderByDesc(PlantDetails::getId)
                    .last("limit 1"));
            sowDate = detail != null ? detail.getBeginActualdate() : null;
        }
        if (sowDate == null && code.getHarvestDate() != null && code.getPlantDays() != null) {
            sowDate = code.getHarvestDate().minusDays(code.getPlantDays());
        }
        return sowDate;
    }

    private record VegCropDates(LocalDate plantingDate, LocalDate sowDate, LocalDate transplantDate,
                                LocalDate recordStart) {
    }

    private VegCropDates resolveVegCropDates(TraceCode code, PlantingRecord planting, LocalDate batchDate, Cycle cycle) {
        if (cycle == null) {
            LocalDate plantingDate = resolveSowDate(code, planting, batchDate);
            return new VegCropDates(plantingDate, null, null, plantingDate);
        }
        PlantDetails detail = cycle.detail();
        List<FarmRecords> records = cycle.records();
        LocalDate sowDate = records.stream()
            .filter(row -> FarmLifecycleRecordService.SOWING.equals(row.getFarmType()))
            .filter(row -> detail.getId().equals(row.getPlantDetailId()))
            .map(FarmRecords::getFarmDate).min(LocalDate::compareTo).orElse(null);
        if (sowDate != null) {
            LocalDate transplantDate = firstFarmDate(records, FarmLifecycleRecordService.TRANSPLANTING);
            return new VegCropDates(null, sowDate,
                transplantDate != null ? transplantDate : detail.getBeginActualdate(), sowDate);
        }

        LocalDate plantingRecordDate = records.stream()
            .filter(row -> FarmLifecycleRecordService.PLANTING.equals(row.getFarmType()))
            .filter(row -> row.getPlantDetailId() == null || detail.getId().equals(row.getPlantDetailId()))
            .min(Comparator.comparing((FarmRecords row) -> row.getPlantDetailId() == null)
                .thenComparing(FarmRecords::getFarmDate))
            .map(FarmRecords::getFarmDate).orElse(null);
        if (Integer.valueOf(1).equals(detail.getTransplantAdjusted())) {
            LocalDate nurseryStart = detail.getBeginActualdate();
            return new VegCropDates(null, nurseryStart, plantingRecordDate, nurseryStart);
        }
        // 没有种植或播种留痕的老茬保留退茬划分后的记录。
        LocalDate recordStart = plantingRecordDate;
        if (recordStart == null && firstFarmDate(records, FarmLifecycleRecordService.SOWING) != null) {
            recordStart = detail.getBeginActualdate();
        }
        LocalDate plantingDate = plantingRecordDate != null ? plantingRecordDate : detail.getBeginActualdate();
        return new VegCropDates(plantingDate, null, null, recordStart);
    }

    private LocalDate firstFarmDate(List<FarmRecords> records, String type) {
        return records.stream().filter(row -> type.equals(row.getFarmType()))
            .map(FarmRecords::getFarmDate).min(LocalDate::compareTo).orElse(null);
    }

    private List<FarmRecords> findVegFarmRecords(Long plotId, String tenantId, PlantingRecord planting, LocalDate batchDate,
                                                 List<Long> cropIds, Cycle cycle, LocalDate recordStart) {
        LocalDate cutoff;
        List<FarmRecords> rows;
        if (cycle != null) {
            cutoff = cycle.endDate() == null ? LocalDate.now(ZoneId.of("Asia/Shanghai")) : cycle.endDate();
            rows = cycle.records();
        } else {
            LocalDate harvestDate = planting == null ? null : toLocalDate(planting.getHarvestDate());
            cutoff = harvestDate == null ? batchDate : harvestDate;
            var query = new LambdaQueryWrapper<FarmRecords>()
                .eq(FarmRecords::getPlotId, plotId)
                .eq(FarmRecords::getTenantId, tenantId)
                .notIn(FarmRecords::getFarmType, VEG_PLOT_RECORD_EXCLUDED)
                .ge(recordStart != null, FarmRecords::getFarmDate, recordStart)
                .le(cutoff != null, FarmRecords::getFarmDate, cutoff);
            if (!cropIds.isEmpty()) {
                query.and(w -> w.isNull(FarmRecords::getCropId).or().in(FarmRecords::getCropId, cropIds));
            }
            rows = farmRecordsMapper.selectList(query);
        }
        return rows.stream()
            .filter(row -> !VEG_PLOT_RECORD_EXCLUDED.contains(row.getFarmType()))
            .filter(row -> recordStart == null || !row.getFarmDate().isBefore(recordStart))
            .filter(row -> cutoff == null || !row.getFarmDate().isAfter(cutoff))
            .sorted(Comparator.comparing(FarmRecords::getFarmDate).reversed()
                .thenComparing(row -> !FarmLifecycleRecordService.HARVEST_START.equals(row.getFarmType()))
                .thenComparing(FarmRecords::getId, Comparator.nullsLast(Comparator.reverseOrder())))
            .toList();
    }

    /** 打包时刻：produce_time 优先，缺则 produce_date；无打包记录返 null。 */
    private Date packTime(ProductProduction pack) {
        if (pack == null) {
            return null;
        }
        return pack.getProduceTime() != null ? pack.getProduceTime() : pack.getProduceDate();
    }

    /**
     * 本追溯码这一批的日期锚点：本批采摘入库日（D-0119）→ 打包日 → 追溯码采摘日；都没有返 null。
     * 用于确定本批对应的种植茬次，避免把同一地块下一茬的种植日期套到上一茬的追溯码上。
     */
    private LocalDate resolveBatchDate(TraceCode code, LocalDateTime harvestInbound, Date packTime) {
        if (harvestInbound != null) {
            return harvestInbound.toLocalDate();
        }
        if (packTime != null) {
            return toLocalDate(packTime);
        }
        return code.getHarvestDate();
    }

    /**
     * 采摘入库的作物优先取流水，历史流水按月台收货记录、原材料产品配置补齐。
     */
    private List<Long> findHarvestCropIds(StockFlow harvestFlow, Long materialId, String tenantId) {
        Long cropId = harvestFlow.getCropId();
        if (cropId == null && FLOW_TYPE_VEG_RECEIVE_IN.equals(harvestFlow.getFlowType())
            && StringUtils.isNotBlank(harvestFlow.getFlowNo())) {
            cropId = vegReceiveMapper.selectSelfCropIdByReceiveNo(tenantId, harvestFlow.getFlowNo());
        }
        return cropId != null ? List.of(cropId) : cropProductMapper.selectCropIdsByProductId(tenantId, materialId);
    }

    /**
     * 外购批次的来源作物（V7 row101）；缺生产记录 / 原材料 / 地块时无从认定，返空 list。
     */
    private List<Long> findOutsourceSourceCropIds(ProductProduction pack, Long plotId, Date packTime) {
        if (pack == null || pack.getMaterialId() == null || plotId == null) {
            return List.of();
        }
        return plantingRecordMapper.selectOutsourceSourceCropIds(pack.getMaterialId(), plotId, packTime);
    }

    /**
     * 仓库种植记录（本批那一茬）。有日期锚点时：先取该地块 harvest_date ≤ 锚点的最近一条（已采过的那一茬；
     * 打包前下一茬已种下、或本茬 plant_date 为空都不会认错），没有再取 plant_date ≤ 锚点的最近一茬；
     * 无锚点时退化为该地块 harvest_date 最近一条。
     * 每一步都先按 plot_id + product_id；exact 命中不到（种植记录 product_id 常为 NULL、与追溯码 product_id 对不上）
     * 则退化为仅按 plot_id——否则果蔬追溯的种植/采摘节点会因 join key 对不上被整体跳过（row74）。
     * {@code cropIds} 非空时，每一步都只在本批来源作物的种植记录里取。
     */
    private PlantingRecord findPlantingRecord(Long plotId, Long productId, LocalDate batchDate,
                                              List<Long> cropIds) {
        if (plotId == null) {
            return null;
        }
        Consumer<LambdaQueryWrapper<PlantingRecord>> crops =
            q -> q.in(!cropIds.isEmpty(), PlantingRecord::getCropId, cropIds);
        if (batchDate == null) {
            return selectPlanting(plotId, productId,
                crops.andThen(q -> q.orderByDesc(PlantingRecord::getHarvestDate)));
        }
        PlantingRecord harvested = selectPlanting(plotId, productId, crops.andThen(
            q -> q.le(PlantingRecord::getHarvestDate, batchDate).orderByDesc(PlantingRecord::getHarvestDate)));
        if (harvested != null) {
            return harvested;
        }
        return selectPlanting(plotId, productId, crops.andThen(
            q -> q.le(PlantingRecord::getPlantDate, batchDate).orderByDesc(PlantingRecord::getPlantDate)));
    }

    private PlantingRecord selectPlanting(Long plotId, Long productId,
                                          Consumer<LambdaQueryWrapper<PlantingRecord>> condition) {
        if (productId != null) {
            PlantingRecord exact = plantingRecordMapper.selectOne(
                plantingRecordQuery(plotId, condition).eq(PlantingRecord::getProductId, productId));
            if (exact != null) {
                return exact;
            }
        }
        return plantingRecordMapper.selectOne(plantingRecordQuery(plotId, condition));
    }

    private LambdaQueryWrapper<PlantingRecord> plantingRecordQuery(Long plotId,
                                                                  Consumer<LambdaQueryWrapper<PlantingRecord>> condition) {
        LambdaQueryWrapper<PlantingRecord> query = new LambdaQueryWrapper<PlantingRecord>()
            .eq(PlantingRecord::getPlotId, plotId);
        condition.accept(query);
        return query.orderByDesc(PlantingRecord::getId).last("limit 1");
    }

    /**
     * 采摘节点时间源：该产品的原材料在<b>生产领用那一刻所在库位</b>上、<b>本追溯码地块</b>最近一次采摘入库的流水时间。
     *
     * <p>口径 D-0119（甲方原话：「取该库位该地块的最后一次入库数据，确保数据和地块是一一对应的」，
     * 在 D-0108「按原材料生产领用的库位取、入库时间要小于生产时间」上加了地块）。四段各对应一个条件：</p>
     * <ol>
     *   <li><b>领用库位</b> —— 打包之前该原材料最后一条生产领用出库流水
     *       （{@code prod_pick_out}）的 {@code warehouse_id}（列名是 D7 遗留，实为库位 FK）。
     *       库位取不到就返 null，由调用方退化到种植记录 / 采摘日，不另起一套旁路。</li>
     *   <li><b>同一原材料 + 采摘类入库</b> —— 毛菜鲜品库 / 蔬菜保鲜库是全场蔬菜共用的冷库，
     *       不按原材料过滤时「该库位最近一次入库」= 冷库里最后进的任意一样菜（生产库 2857 个果蔬码
     *       会有 2440 个被改成与本产品无关的同一批日期）；入库类型只认采摘类
     *       （{@code veg_stock_in} 毛菜保鲜库入库、{@code veg_receive_in} 果蔬月台收货），
     *       否则会取到生产退回、门店退回、以及初始库存铺底行（{@code flow_date} 2026-07-30 23:59:59）。</li>
     *   <li><b>本地块</b> —— 同一库位常混放多个地块的同一样菜；不按地块过滤时会取到同库位里<b>另一个地块</b>
     *       更晚进的那批，C 端页面就会把 A 地块的编号和 B 地块的采摘时间并排显示（生产库 2960 个果蔬码里有
     *       981 个是这样，最大偏 27 天）。两类采摘入库流水都带 {@code plot_id}（按地块篮入库）。
     *       追溯码自身没有地块（生产 228 个）时不加这个条件——没有地块就无从一一对应，仍按库位取。
     *       库位上找不到本地块的采摘入库就返 null，<b>不回退去取别的地块</b>。</li>
     *   <li><b>入库早于打包</b> —— 装进这个产品的菜不可能是它打包之后才入库的。</li>
     * </ol>
     *
     * <p>⚠️ <b>地块这个条件在 staging 上测不出差别</b>：staging 每个库位只进过一个地块的菜，
     * 加不加地块答案都一样，只有生产的数据密度才暴露。</p>
     *
     * @return 打包时刻之前、该库位上本地块该原材料最近一笔采摘入库流水；缺任一环返回 {@code null}
     */
    private StockFlow resolveHarvestInbound(Long materialProductId, Long plotId, Date packTime) {
        if (materialProductId == null) {
            return null;
        }
        Long pickLocationId = resolvePickLocationId(materialProductId, plotId, packTime);
        if (pickLocationId == null) {
            return null;
        }
        LambdaQueryWrapper<StockFlow> w = new LambdaQueryWrapper<StockFlow>()
            .eq(StockFlow::getWarehouseId, pickLocationId)
            .eq(StockFlow::getProductId, materialProductId)
            .eq(plotId != null, StockFlow::getPlotId, plotId)
            .eq(StockFlow::getInoutType, INOUT_IN)
            .in(StockFlow::getFlowType, HARVEST_INBOUND_FLOW_TYPES)
            .le(packTime != null, StockFlow::getFlowDate, packTime)
            .orderByDesc(StockFlow::getFlowDate)
            .orderByDesc(StockFlow::getId)
            .last("limit 1");
        return stockFlowMapper.selectOne(w);
    }

    /**
     * 本产品的原材料是从哪个库位领出去生产的（D-0119 第一步）。
     *
     * <p>取打包时刻之前该原材料最后一条生产领用出库流水的库位。地块已知时一并对齐 —— 同一原材料
     * 同日可能从不同地块各领一次，带上地块才落在本产品那一次领用上；地块为空（生产库 2857 个果蔬码
     * 里有 228 个）则只按原材料取，仍好过整段取不到。</p>
     */
    private Long resolvePickLocationId(Long materialProductId, Long plotId, Date packTime) {
        StockFlow pick = stockFlowMapper.selectOne(new LambdaQueryWrapper<StockFlow>()
            .eq(StockFlow::getProductId, materialProductId)
            .eq(StockFlow::getInoutType, INOUT_OUT)
            .eq(StockFlow::getFlowType, FLOW_TYPE_PROD_PICK_OUT)
            .eq(plotId != null, StockFlow::getPlotId, plotId)
            .le(packTime != null, StockFlow::getFlowDate, packTime)
            .orderByDesc(StockFlow::getFlowDate)
            .orderByDesc(StockFlow::getId)
            .last("limit 1"));
        return pick == null ? null : pick.getWarehouseId();
    }

    /**
     * 种植节点时分秒源：取本茬（开工日 = 当次种植日）种植明细的 {@code create_time}（DATETIME，录入时刻，有时分秒）；
     * 当次种植日未知时按 plot 取最近一条。
     *
     * <p>种植日 {@code plant_date} 是 DATE 无时分秒，故用种植明细录入时刻近似「种植完成时间」（与产品生产节点
     * 取 produce_time 录入时刻同理）；无种植明细返 null（调用方退化种植日 0 点）。</p>
     */
    private LocalDateTime resolvePlantRecordTime(Long plotId, LocalDate sowDate) {
        if (plotId == null) {
            return null;
        }
        PlantDetails detail = plantDetailsMapper.selectOne(
            new LambdaQueryWrapper<PlantDetails>()
                .eq(PlantDetails::getPlotId, plotId)
                .eq(sowDate != null, PlantDetails::getBeginActualdate, sowDate)
                .orderByDesc(PlantDetails::getBeginActualdate)
                .orderByDesc(PlantDetails::getId)
                .last("limit 1"));
        return detail != null ? toLocalDateTime(detail.getCreateTime()) : null;
    }

    /** 时间非空才补节点（避免显示无意义空时间工序行）。 */
    private void addProcessNode(List<PublicTraceVo.TimelineNode> timeline,
                                String traceContent, LocalDateTime time) {
        addProcessNode(timeline, traceContent, time, null);
    }

    /** 时间非空才补节点；operatorName 可空（种植/采摘传班组名，邓博 row19）。 */
    private void addProcessNode(List<PublicTraceVo.TimelineNode> timeline,
                                String traceContent, LocalDateTime time, String operatorName) {
        if (time == null) {
            return;
        }
        PublicTraceVo.TimelineNode node = new PublicTraceVo.TimelineNode();
        node.setTraceContent(traceContent);
        node.setTraceTime(time);
        node.setOperatorName(operatorName);
        timeline.add(node);
    }

    /** {@code java.util.Date} / {@code java.sql.Date} → LocalDate（sql.Date.toInstant 会抛 UOE，单独走 toLocalDate）。 */
    private LocalDate toLocalDate(Date date) {
        if (date == null) {
            return null;
        }
        if (date instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        return date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
    }

    /** {@code java.util.Date} / {@code java.sql.Date} → LocalDateTime（sql.Date 无时分秒，取当日 0 点）。 */
    private LocalDateTime toLocalDateTime(Date date) {
        if (date == null) {
            return null;
        }
        if (date instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate().atStartOfDay();
        }
        return date.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();
    }

    private LocalDateTime atDayStart(LocalDate date) {
        return date == null ? null : date.atStartOfDay();
    }

    /** 门店信息块（pork/veg 共用）：trace_code.store_id → Store name/address；无 store_id → 不 set（前端隐藏）。 */
    private void fillStore(PublicTraceVo vo, TraceCode code) {
        if (code.getStoreId() == null) {
            return;
        }
        Store s = storeMapper.selectById(code.getStoreId());
        if (s != null) {
            PublicTraceVo.StoreBlock storeBlock = new PublicTraceVo.StoreBlock();
            storeBlock.setName(s.getStoreName());
            storeBlock.setAddress(s.getAddress());
            storeBlock.setManagerPhone(s.getManagerPhone());
            // 门店配图（row146）：image_oss_id 解析 URL，无图为 null（前端默认图兜底）
            storeBlock.setImageUrl(s.getImageOssId() == null
                ? null : resolveOssUrl(String.valueOf(s.getImageOssId())));
            // 店长微信二维码（row165）：manager_wechat_oss_id 解析 URL，无图为 null（前端整块隐藏）
            storeBlock.setManagerWechatUrl(s.getManagerWechatOssId() == null
                ? null : resolveOssUrl(String.valueOf(s.getManagerWechatOssId())));
            vo.setStore(storeBlock);
        }
    }

    private List<PublicTraceVo.PlotRecordRow> toPlotRecordRows(List<FarmRecords> records) {
        List<PublicTraceVo.PlotRecordRow> rows = new ArrayList<>(records.size());
        for (FarmRecords r : records) {
            PublicTraceVo.PlotRecordRow row = new PublicTraceVo.PlotRecordRow();
            row.setDate(r.getFarmDate());
            row.setWorkType(r.getFarmType());
            rows.add(row);
        }
        return rows;
    }

    /**
     * 该地块历史种植作物：按 plot_id 查 {@code t_plant_plant_details}（种植起始日倒序），
     * 关联作物名/图。无种植记录 → 空 list（前端整块隐藏）。
     * 生长天数 = 采摘日（实际 begin_harvestdate 缺则计划 earliest_harvestdate）− 种植日（begin_actualdate）；任一缺 → null。
     */
    private List<PublicTraceVo.PlotCropHistoryRow> buildPlotCropHistory(Long plotId) {
        List<PlantDetails> details = plantDetailsMapper.selectList(
            new LambdaQueryWrapper<PlantDetails>()
                .eq(PlantDetails::getPlotId, plotId)
                .orderByDesc(PlantDetails::getBeginActualdate)
                .orderByDesc(PlantDetails::getId));
        if (details.isEmpty()) {
            return new ArrayList<>();
        }
        // 批量取作物名 + 图（一次查，避免 N+1）
        List<Long> cropIds = details.stream()
            .map(PlantDetails::getCropId).filter(Objects::nonNull).distinct().toList();
        Map<Long, CropInfo> cropMap = cropIds.isEmpty() ? Collections.emptyMap()
            : cropInfoMapper.selectByIds(cropIds).stream()
                .collect(Collectors.toMap(CropInfo::getId, c -> c, (a, b) -> a));
        List<PublicTraceVo.PlotCropHistoryRow> rows = new ArrayList<>(details.size());
        for (PlantDetails d : details) {
            PublicTraceVo.PlotCropHistoryRow row = new PublicTraceVo.PlotCropHistoryRow();
            CropInfo crop = d.getCropId() == null ? null : cropMap.get(d.getCropId());
            if (crop != null) {
                row.setCropName(crop.getCropName());
                row.setImageUrl(resolveOssUrl(crop.getCropImagePreview()));
            }
            LocalDate start = d.getBeginActualdate();
            LocalDate end = d.getBeginHarvestdate() != null
                ? d.getBeginHarvestdate() : d.getEarliestHarvestdate();
            row.setStartDate(start);
            row.setEndDate(end);
            row.setGrowthDays(calcGrowthDays(start, end));
            rows.add(row);
        }
        return rows;
    }

    /** 生长天数 = end − start（天）；任一缺或负 → null。 */
    private Integer calcGrowthDays(LocalDate start, LocalDate end) {
        if (start == null || end == null) {
            return null;
        }
        long days = ChronoUnit.DAYS.between(start, end);
        return days >= 0 ? (int) days : null;
    }

    /** 日龄 = 目标日 − 出生日（天）；任一缺或负 → null（与生长天数同款日差逻辑）。 */
    private Integer calcAgeDays(LocalDate birthDate, LocalDate targetDate) {
        return calcGrowthDays(birthDate, targetDate);
    }

    private List<PublicTraceVo.OrganicCertRow> buildOrganicCerts(TraceCode code) {
        List<PublicTraceVo.OrganicCertRow> certs = new ArrayList<>();
        Set<Long> seenCertIds = new HashSet<>();
        // 作物有机证书（row149）：追溯码 crop_cert_id 在「一证多作物」重构后废弃恒 NULL，改按
        // 产品 → 作物（主产品）→ 关联表 t_plant_crop_organic_rel 解析当前有效证书（可多张）。
        if (code.getProductId() != null) {
            for (Long certId : vegDisplayNameMapper.selectVegOrganicCertIds(code.getProductId())) {
                CropOrganic c = certId == null ? null : cropOrganicMapper.selectById(certId);
                if (c != null && seenCertIds.add(certId)) {
                    PublicTraceVo.OrganicCertRow row = new PublicTraceVo.OrganicCertRow();
                    row.setCertType("crop");
                    row.setImageUrl(resolveCertImage(c.getCropImagePreview(), c.getCropImageUrl()));
                    row.setImageUrls(resolveCertImages(c.getCropImagePreview(), c.getCropImageUrl()));
                    row.setIssuer(c.getCropCertCompany());
                    row.setCertNo(c.getCropCertNo());
                    row.setValidTo(c.getCropCertValid());
                    certs.add(row);
                }
            }
        }
        // 兼容旧单值 crop_cert_id（一证多作物重构前生成的码；当前恒 NULL，保留避免历史码有机证书回归）
        if (code.getCropCertId() != null && seenCertIds.add(code.getCropCertId())) {
            CropOrganic c = cropOrganicMapper.selectById(code.getCropCertId());
            if (c != null) {
                PublicTraceVo.OrganicCertRow row = new PublicTraceVo.OrganicCertRow();
                row.setCertType("crop");
                row.setImageUrl(resolveCertImage(c.getCropImagePreview(), c.getCropImageUrl()));
                row.setImageUrls(resolveCertImages(c.getCropImagePreview(), c.getCropImageUrl()));
                row.setIssuer(c.getCropCertCompany());
                row.setCertNo(c.getCropCertNo());
                row.setValidTo(c.getCropCertValid());
                certs.add(row);
            }
        }
        if (code.getPlotCertId() != null) {
            PlotOrganic p = plotOrganicMapper.selectById(code.getPlotCertId());
            if (p != null) {
                PublicTraceVo.OrganicCertRow row = new PublicTraceVo.OrganicCertRow();
                row.setCertType("plot");
                row.setImageUrl(resolveCertImage(p.getOrganicImagePreview(), p.getOrganicImageUrl()));
                row.setImageUrls(resolveCertImages(p.getOrganicImagePreview(), p.getOrganicImageUrl()));
                row.setIssuer(p.getOrganicCompany());
                row.setCertNo(p.getOrganicNo());
                row.setValidTo(p.getOrganicValid());
                certs.add(row);
            }
        }
        return certs;
    }

    // ============================ gift 分支 ============================

    private void fillGift(PublicTraceVo vo, TraceCode code) {
        List<PublicTraceVo.ComponentRow> components = new ArrayList<>();
        String json = code.getGiftComponents();
        // V1 gift_components 写 NULL（子码 V3），解析为空 list；
        // 有数据时按 [{subType,subTraceCode,productName}] JSON 数组解析（Jackson，对齐 ruoyi 序列化）
        if (StringUtils.isNotBlank(json)) {
            try {
                List<Dict> arr = JsonUtils.parseArrayMap(json);
                if (arr != null) {
                    for (Dict jo : arr) {
                        PublicTraceVo.ComponentRow row = new PublicTraceVo.ComponentRow();
                        row.setSubType(strOf(jo.get("subType")));
                        row.setSubTraceCode(strOf(jo.get("subTraceCode")));
                        row.setProductName(strOf(jo.get("productName")));
                        components.add(row);
                    }
                }
            } catch (Exception e) {
                // gift_components 非标准 JSON 数组（V1 预留场景）→ 返空 list，不阻塞主链路
                log.warn("[trace-public] gift_components 解析失败 produceCode={}: {}",
                    code.getProduceCode(), e.getMessage());
            }
        }
        vo.setComponents(components);
    }

    // ============================ 内部辅助 ============================

    /** ossId（单个或逗号分隔，取首个 url）→ 可访问 URL；无 oss 返 null。 */
    private String resolveOssUrl(String ossIds) {
        if (StringUtils.isBlank(ossIds)) {
            return null;
        }
        String urls = ossService.selectUrlByIds(ossIds);
        if (StringUtils.isBlank(urls)) {
            return null;
        }
        // 多图取首张展示
        int comma = urls.indexOf(',');
        return comma >= 0 ? urls.substring(0, comma) : urls;
    }

    /**
     * 有机证书图 URL（row157）：缩略图 ossId 优先，为空则回落原图 ossIds 首张。
     * <p>admin 有机证书配置表单（cropOrganic / plotOrganic）只上传到原图列
     * （{@code crop_image_url} / {@code organic_image_url}），缩略图列
     * （{@code crop_image_preview} / {@code organic_image_preview}）恒空——只读缩略图列会导致追溯页有机认证无图。</p>
     */
    private String resolveCertImage(String previewOssId, String originOssIds) {
        return resolveOssUrl(StringUtils.isNotBlank(previewOssId) ? previewOssId : originOssIds);
    }

    /**
     * 有机证书全部图 URL（row162）：缩略图 ossId 优先、为空回落原图 ossIds；CSV 多图全解析
     * （一证多图，追溯页自适应网格全部展示，不再只取首张）。无图返空 list。
     */
    private java.util.List<String> resolveCertImages(String previewOssId, String originOssIds) {
        String ossIds = StringUtils.isNotBlank(previewOssId) ? previewOssId : originOssIds;
        if (StringUtils.isBlank(ossIds)) {
            return java.util.Collections.emptyList();
        }
        String urls = ossService.selectUrlByIds(ossIds);
        if (StringUtils.isBlank(urls)) {
            return java.util.Collections.emptyList();
        }
        return java.util.Arrays.stream(urls.split(","))
            .map(String::trim)
            .filter(StringUtils::isNotBlank)
            .toList();
    }

    /** 农场名（sys_farm，无 djs 实体，走 admin farm-name mapper 自定义 SQL）。 */
    private String resolveFarmName(Long farmId) {
        if (farmId == null) {
            return null;
        }
        List<Map<String, Object>> rows = traceFarmNameMapper.selectFarmNames(List.of(farmId), DEFAULT_TENANT);
        return rows.stream().findFirst()
            .map(m -> m.get("farmName")).map(String::valueOf).orElse(null);
    }

    /** operatorId → nick_name（直查 sys_user，不走翻译注解：@SaIgnore 端翻译上下文缺失）。 */
    private Map<Long, String> resolveOperatorNames(List<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return traceUserNameMapper.selectUserNames(userIds).stream()
            .filter(m -> m.get("userId") != null && m.get("nickName") != null)
            .collect(Collectors.toMap(
                m -> ((Number) m.get("userId")).longValue(),
                m -> String.valueOf(m.get("nickName")),
                (a, b) -> a));
    }

    private LocalDateTime findEventTime(List<PublicTraceVo.TimelineNode> timeline, String traceContent) {
        if (timeline == null) {
            return null;
        }
        return timeline.stream()
            .filter(n -> traceContent.equals(n.getTraceContent()))
            .map(PublicTraceVo.TimelineNode::getTraceTime)
            .findFirst().orElse(null);
    }

    private String toStr(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString();
    }

    /** 千克 → 克整数字符串（肉品打包 product_weight 存 kg，猪肉追溯页按克展示，如 0.500kg → "500g"）。 */
    private String toGramStr(BigDecimal kg) {
        if (kg == null) {
            return null;
        }
        return kg.multiply(new BigDecimal("1000")).stripTrailingZeros().toPlainString() + "g";
    }

    private String strOf(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
