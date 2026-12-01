package org.dromara.djs.warehouse.pack.service.impl;

import org.dromara.djs.warehouse.tare.domain.ScaleReading;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.djs.common.base.DjsBaseServiceImpl;
import org.dromara.djs.common.encoder.BizCodeType;
import org.dromara.djs.common.encoder.IBizCodeGenerator;
import org.dromara.djs.common.store.domain.Store;
import org.dromara.djs.common.store.mapper.StoreMapper;
import org.dromara.djs.plant.plot.domain.PlotInfo;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.dromara.djs.warehouse.check.service.IStockCheckService;
import org.dromara.djs.warehouse.cross.domain.BarInfo;
import org.dromara.djs.warehouse.cross.mapper.BarInfoMapper;
import org.dromara.djs.warehouse.demand.domain.DemandManage;
import org.dromara.djs.warehouse.demand.mapper.DemandManageMapper;
import org.dromara.djs.warehouse.flow.domain.StockFlow;
import org.dromara.djs.warehouse.flow.mapper.StockFlowMapper;
import org.dromara.djs.warehouse.location.domain.LocationInfo;
import org.dromara.djs.warehouse.location.mapper.LocationInfoMapper;
import org.dromara.djs.warehouse.loss.domain.LossFlow;
import org.dromara.djs.warehouse.pack.domain.ProductProduction;
import org.dromara.djs.warehouse.pack.domain.bo.CeleryPackBo;
import org.dromara.djs.warehouse.pack.domain.bo.DryPackBo;
import org.dromara.djs.warehouse.pack.domain.bo.GiftPackBo;
import org.dromara.djs.warehouse.pack.domain.bo.MarkDamageBo;
import org.dromara.djs.warehouse.pack.domain.bo.VegPackBo;
import org.dromara.djs.warehouse.pack.domain.bo.WarehouseOutBo;
import org.dromara.djs.warehouse.pack.domain.bo.WhiteBarOutBo;
import org.dromara.djs.warehouse.pack.domain.query.ProductProductionQuery;
import org.dromara.djs.warehouse.pack.domain.query.WhiteBarShipmentQuery;
import org.dromara.djs.warehouse.pack.domain.vo.ProductProductionGroupVo;
import org.dromara.djs.warehouse.pack.domain.vo.ProductProductionVo;
import org.dromara.djs.warehouse.pack.domain.vo.StoreDemandCopiesVo;
import org.dromara.djs.warehouse.pack.domain.vo.VegDailyLossVo;
import org.dromara.djs.warehouse.pack.domain.vo.WhiteBarShipmentVo;
import org.dromara.djs.warehouse.pack.mapper.ProductProductionMapper;
import org.dromara.djs.warehouse.pack.service.IProductProductionService;
import org.dromara.djs.warehouse.product.domain.ProductInfo;
import org.dromara.djs.warehouse.product.domain.ProductInhouse;
import org.dromara.djs.warehouse.product.mapper.ProductInfoMapper;
import org.dromara.djs.warehouse.product.mapper.ProductInhouseMapper;
import org.dromara.djs.warehouse.stock.domain.LocationStock;
import org.dromara.djs.warehouse.stock.mapper.LocationStockMapper;
import org.dromara.djs.warehouse.trace.domain.TraceContentConst;
import org.dromara.djs.warehouse.trace.service.ITraceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 发货产品生产记录 Service 实现（WMS-PACK-001）。
 *
 * <h3>4 业态打包跨表事务</h3>
 * <p>每业态 service 方法 @Transactional 跨 4 表（参 D9 WMS-PIG-002 范式）：</p>
 * <ol>
 *   <li>校验来源 {@code product_inhouse} 存在 + 未消耗（V1 软删模型）</li>
 *   <li>INSERT {@code product_production}（status='packed' / produceNo 业务码 / 凭证图）</li>
 *   <li>row42：生产产品不入库 —— 不写 pack_in 流水、不进 location_stock，发货 ship_out 才出账</li>
 *   <li>软删 inhouse row（V1 简化：一次打包消费整 row；分次打包需 mp 端多次提交）</li>
 *   <li>{@code traceService.genCode} 生成追溯码回填 {@code trace_code} + recordEvent(in_stock)（TRC-CORE-001）</li>
 * </ol>
 *
 * <h3>礼盒打包（礼盒为独立成品）</h3>
 * <p>礼盒不再有组件清单（BOM）：打 N 盒只产出 N 盒礼盒成品（{@code product_production} 1 行）
 * 并扣减门店礼盒需求，不查/不消耗任何组件库存。</p>
 *
 * <h3>produce_no 业务码生成</h3>
 * <p>{@code yyMMdd + 前缀 + 4 位序号}，前缀 Z=猪肉 / G=果蔬 / B=白条 / H=干货 / D=鸡蛋 / L=礼盒。
 * 走 {@link IBizCodeGenerator} 的 {@link BizCodeType#PRODUCE_NO} 规则（按业态前缀分桶递增 +
 * Redisson 锁 + 序号表 UNIQUE 双保护）。</p>
 *
 * @author djs
 * @since WMS-PACK-001
 */
@Slf4j
@Service
public class ProductProductionServiceImpl
    extends DjsBaseServiceImpl<ProductProductionMapper, ProductProduction>
    implements IProductProductionService {

    /** stock_flow.inout_type CHAR(3) OT=出库（doc/11 §2.3 R10 码值仅 IN/OT，沿 PigCutRecordServiceImpl 范式）。 */
    private static final String INOUT_OUT = "OT";
    /** 白条出库 flow_type（邓博 row13：白条离白条库统一「白条出库」，去向区分白条分割 / 发货月台 / 仓库出库）。 */
    private static final String FLOW_TYPE_CUT_OUT = "cut_out";
    /** 损耗出库 flow_type（邓博 row17：白条领用残量清零流水，与物资损耗共用字典码）。 */
    private static final String FLOW_TYPE_LOSS = "loss";
    /** 出库去向：发货月台。 */
    private static final String STOCK_OUT_DEST_SHIP_DOCK = "ship_dock";

    /**
     * 预冷损耗类型（字典 {@code djs_loss_type}）：白条入白条库重 − 出白条库重（口径同 cut 模块
     * {@code PigCutRecordServiceImpl.LOSS_TYPE_PRECOOL}）。发货月台 / 仓库出库离白条库时补记。
     */
    private static final String LOSS_TYPE_PRECOOL = "precool_loss";
    /** 白条出库损耗来源业务标识（loss_flow.source_biz_type）。 */
    private static final String LOSS_SOURCE_BIZ_WHITEBAR_OUT = "whitebar_out";

    /** stock_flow.flow_type 业务类型。 */
    private static final String FLOW_TYPE_PACK_IN = "pack_in";

    /** djs_pack_status 字典码值。 */
    private static final String PACK_STATUS_PACKED = "packed";

    /** V1 单租户常量（未启全局 MP 多租户拦截器；原生 @Update / @Select 需显式带 tenant_id）。 */
    private static final String TENANT_V1 = "1001";

    /**
     * product_inhouse.source 值：warehouse=仓库分割产（WMS-PIG-002 / WMS-VEG-001）。
     *
     * <p>5 个打包/出库来源 picker 与 {@link #requireActiveInhouse} 只认 warehouse 来源 inhouse，
     * 排除门店现场分割（source='store'，STR-SPLIT-001），实现跨域库存隔离。</p>
     */
    private static final String SOURCE_WAREHOUSE = "warehouse";

    /**
     * 果蔬 / 干货 / 肉品 / 芹菜 四个「今日领用来源」picker 的返回行数上限。
     *
     * <p>row60：这四个 picker 的返回集<b>就是</b>前端算「领用剩余重量」的数据源（按原材料/地块/耳号跨行求和），
     * 而扣减侧的来源池（{@code resolve*SourcePool}）不设上限、且按 {@code id 升序} FIFO 消耗 ——
     * picker 若按 {@code id 降序} 截断，被截掉的恰恰是 FIFO 最先吃的那几行，于是「打包了但领用剩余重量不降」，
     * row60 那个「屏幕数字与实际扣减对不上」换个形态复发。原值 50 在一天内领用行较多（每领一篮产一行）时够呛，
     * 提到 500 让展示集在现实量级下恒等于扣减池。</p>
     */
    private static final String SOURCE_PICKER_LIMIT = "LIMIT 500";

    /** djs_yes_no 字典码值。 */
    private static final Integer YN_NO = 0;

    /** 礼盒归属类型（belong_type）：礼盒 = product_type=1 自产 + belong_type=gift_box（djs_product_type 已废弃 3）。 */
    private static final String BELONG_TYPE_GIFT_BOX = "gift_box";

    /** 发送位置=礼盒：该打包成品是礼盒组件，预留给礼盒打包消耗，不进发货月台、不扣门店直接需求。 */
    private static final String DELIVER_DEST_GIFT = "gift";

    /** 发送位置=后台出库（V6 row115）：仓库出库产出行专用标记，据此挡在发货月台可发清单之外。 */
    private static final String DELIVER_DEST_WAREHOUSE_OUT = "warehouse_out";

    /** 白条/猪肉业态（WMS-WHITEBAR-SHIP-001 出库发货来源校验）。 */
    private static final String BELONG_TYPE_WHITE_BAR = "white_bar";
    private static final String BELONG_TYPE_PORK = "pork";

    /** 果蔬业态（V4 果蔬打包 product_material 校验 + 日损耗聚合）。 */
    private static final String BELONG_TYPE_VEGETABLE = "vegetable";
    private static final String YELLOW_CARROT_MATERIAL_CODE = "Y0309";

    /** 打包台「当天」时区：与发货月台 {@code SHIP_TODAY_ZONE} 一致，避免非 UTC+8 实例跨日归错天。 */
    private static final ZoneId PACK_TODAY_ZONE = ZoneId.of("Asia/Shanghai");


    /**
     * 打包实称相对单包规则（{@code product_info.material_num}）的允许超出百分比。
     *
     * <p><b>非对称</b>：只能大于不能小于 —— 短斤少两是不能发出去的，多给一点可以。
     * 超出该百分比也只是提示、操作员确认后仍可提交（现场秤精度有限，硬拒会卡死打包台）。
     * 邓博 2026-07-30 产品测试后确认口径。</p>
     */
    private static final int PACK_MEASURE_OVER_TOLERANCE_PERCENT = 3;
    /** 允许上界系数 = 1 + 允许超出（1.03）。 */
    private static final BigDecimal PACK_MEASURE_UPPER_FACTOR =
        BigDecimal.ONE.add(BigDecimal.valueOf(PACK_MEASURE_OVER_TOLERANCE_PERCENT, 2));
    /**
     * 「超出上限」异常文案里的稳定标识串——admin / mp 靠它识别「该弹二次确认框」而非普通报错，
     * 改动必须同步 {@code miniapp/src/api/warehouse/pack.ts} 的 {@code PACK_MEASURE_DEVIATION_MARKER}。
     *
     * <p>⚠️ <b>低于规则重量的异常不带这个串</b> —— 前端匹配不到标识就走普通报错、不给「继续」按钮，
     * 硬拒就是靠这个区分实现的。</p>
     */
    private static final String PACK_MEASURE_DEVIATION_MARKER =
        "超出" + PACK_MEASURE_OVER_TOLERANCE_PERCENT + "%";

    /**
     * 其他产品（egg/dry_good/other）打包来源业态白名单（统一目标模型 G5）。
     *
     * <p>这三类「其他业态食品」走与果蔬/肉品同构的「领用产 inhouse → dry 打包」路径：
     * 物资领用其原料（{@code product_attr=2}）经 {@code MatFlowServiceImpl.bridgeMaterialInhouse}
     * 产 inhouse（{@code produce_date=今天}），{@code listSourceForDry} 只读这三类今天领用的原料
     * inhouse 当来源（不再裸捞全表，避免跨业态污染）。pork/white_bar/vegetable 走各自来源接口。</p>
     */
    private static final List<String> BELONG_TYPES_OTHER_PACK = List.of("egg", "dry_good", "other");

    /**
     * 「其他产品打包」按打包量拆产出记录的单次上限（V6 row47）。
     *
     * <p>打包量 N 会落成 N 条 {@code product_production}，每条各生成一个 produce_no（Redisson 锁 + 序号表），
     * 全在一个事务里。N 的业务上界本已由「不得超过门店剩余需求总量」（{@link #deductDemandOnPack}）与
     * 「领用剩余量」（{@link #requireInhouseEnough}）夹住，这里只做兜底：防手改请求 / 误录 99999 把事务撑爆。</p>
     */
    private static final int MAX_DRY_PACK_SPLIT = 500;

    /** {@code product_production.product_weight / material_consume} 列精度 DECIMAL(12,3)。 */
    private static final int PRODUCTION_WEIGHT_SCALE = 3;

    /** djs_product_attr 字典码值：2=原材料（打包来源只认原料 inhouse，不混成品）。 */
    private static final Integer PRODUCT_ATTR_MATERIAL = 2;

    /**
     * V4 果蔬日损耗聚合 flow_type（领用 / 打包 / 退回 / 饲喂）。
     *
     * <p>口径校正（findings 步14 决策 a）：日损耗 = 领用 − 打包 − 退回 − 饲喂。</p>
     * <ul>
     *   <li>领用 = {@code pick_out}（物资领用模块 {@code MatFlowServiceImpl.pick} 写的领用出库流水）；
     *       原 {@code veg_stock_in}（毛菜处理间入库）口径错误，已弃用。</li>
     *   <li>打包 = {@code pack_in}（果蔬打包 {@code submitVegPack} 写 pack_in 入库；不写 pack_consume，
     *       原取 {@code pack_consume} 恒 0）。</li>
     *   <li>退回 = {@code return_in}（物资领用退回，口径不变）。</li>
     *   <li>饲喂：物资领用 V1 无果蔬饲喂操作，该项恒 0（见 {@link #queryVegDailyLoss}）。</li>
     * </ul>
     */
    private static final String FLOW_TYPE_PICK_OUT = "pick_out";
    /** 领用退回入库（统计口径，与 MatFlowServiceImpl.returnBack 写入对齐：FIX-WMS-FLOWDICT-001 起 pick_return_in）。 */
    private static final String FLOW_TYPE_RETURN_IN = "pick_return_in";

    private final ProductInhouseMapper productInhouseMapper;
    private final ProductInfoMapper productInfoMapper;
    private final LocationInfoMapper locationInfoMapper;
    private final LocationStockMapper locationStockMapper;
    private final StockFlowMapper stockFlowMapper;
    private final StoreMapper storeMapper;
    private final PlotInfoMapper plotInfoMapper;
    private final DemandManageMapper demandManageMapper;
    private final BarInfoMapper barInfoMapper;
    private final IBizCodeGenerator bizCodeGenerator;
    private final ITraceService traceService;
    private final IStockCheckService stockCheckService;

    /**
     * 白条领用收口（FIX-WMS-CUTPICKUP-SPLIT-001）：发货掉一个燎毛产出行后，若该白条所有行已处理完且有
     * 分割领用行，委托 cut service 推 pending_cut + 建整猪 cut_record。@Lazy 字段注入（非构造器）——
     * 避免改构造器签名破坏既有单测 + 防潜在初始化次序问题；仅 whiteBarOut 用，按需触发。
     */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private org.dromara.djs.warehouse.cut.service.IPigCutRecordService pigCutService;

    /**
     * 白条离白条库补记预冷损耗（bug5：发货月台 / 仓库出库漏记预冷损耗）。@Lazy 字段注入（非构造器）——
     * 同 pigCutService，避免改构造器签名破坏既有单测。{@code record} 内部对 lossWeight&lt;=0 自动跳过。
     */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private org.dromara.djs.warehouse.loss.service.ILossFlowService lossFlowService;

    /**
     * DENGBO-R16：打包 / 生产定格展示名（果蔬按原材料作物有机证书取产品名 / 别名）。字段注入（非构造器）——
     * 同 pigCutService / lossFlowService，避免改构造器签名破坏既有单测。
     */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private org.dromara.djs.warehouse.product.service.IProductDisplayNameResolver displayNameResolver;

    /**
     * DENGBO-R16：产出记录定格展示名 = 果蔬按原材料作物有机证书取产品名 / 别名，其余业态产品名。
     * 冗余列 {@code product_production.product_name} 一次定格（生产列表 / 果蔬打包间读该冗余列 MAX(product_name)），
     * 产品事后改名 / 证书过期不影响历史产出记录。resolver 内部兜底 productName，绝不返回空。
     *
     * <p>{@code displayNameResolver} 为 {@code @Lazy} 字段注入；无 Spring 上下文（单测直接 new）时为 null，
     * 此时兜底产品当前名（不 NPE，等价旧行为）。</p>
     */
    private String resolveProductionName(ProductInfo product) {
        if (displayNameResolver == null) {
            return product.getProductName();
        }
        return displayNameResolver.resolveDisplayName(product.getId(), product.getProductName());
    }

    public ProductProductionServiceImpl(ProductProductionMapper baseMapper,
                                        ProductInhouseMapper productInhouseMapper,
                                        ProductInfoMapper productInfoMapper,
                                        LocationInfoMapper locationInfoMapper,
                                        LocationStockMapper locationStockMapper,
                                        StockFlowMapper stockFlowMapper,
                                        StoreMapper storeMapper,
                                        PlotInfoMapper plotInfoMapper,
                                        DemandManageMapper demandManageMapper,
                                        BarInfoMapper barInfoMapper,
                                        IBizCodeGenerator bizCodeGenerator,
                                        ITraceService traceService,
                                        IStockCheckService stockCheckService) {
        super(baseMapper);
        this.productInhouseMapper = productInhouseMapper;
        this.productInfoMapper = productInfoMapper;
        this.locationInfoMapper = locationInfoMapper;
        this.locationStockMapper = locationStockMapper;
        this.stockFlowMapper = stockFlowMapper;
        this.storeMapper = storeMapper;
        this.plotInfoMapper = plotInfoMapper;
        this.demandManageMapper = demandManageMapper;
        this.barInfoMapper = barInfoMapper;
        this.bizCodeGenerator = bizCodeGenerator;
        this.traceService = traceService;
        this.stockCheckService = stockCheckService;
    }

    /**
     * 蔬菜打包。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submitVegPack(VegPackBo bo) {
        Long userId = currentUserIdSafe();
        Date now = new Date();

        // Step 1：校验来源 product_inhouse 存在 + 未消耗
        ProductInhouse src = requireActiveInhouse(bo.getSourceInhouseId());
        // Step 2：校验目标产品存在 + 是发货品
        ProductInfo product = requireDeliveryProduct(bo.getProductId());
        validateYellowCarrotMaterial(product, src);
        // 果蔬实称对打包规则「只能大于不能小于」：低于规则重量硬拒；超出 3% 弹提示、确认后可继续。
        validatePackMeasureRule(product, bo.getProductWeight(), bo.getAllowOverMeasure());
        // Step 2.5：果蔬打包来源原材料库存校验（V4，果疏产品全流程处理.docx）：
        // 目标果蔬成品若配了 product_material（关联来源原材料果蔬产品），则按 doc 规则
        // "领用果蔬重量（来源原材料库存）< 打包成品重量 → 拦截禁止"。
        // fail-fast 放在任何写操作之前；未配 product_material → 降级跳过校验 + warn（不阻塞）。
        // 注意：果蔬不在此扣减原材料库存（来源消耗 = consumePoolFifo 按实重跨行部分扣减）。
        // row60：库存判定按「同原材料 + 同地块」今日领用来源池**总重**（不分库位），而非前端挑中的那一条行余量 ——
        // 与卡片「领用剩余重量」（前端同样按 原材料+地块 跨行求和）同源，修「显示 2117g 却报当前 0.117」。
        // 池口径由**来源行的业态**决定（见 resolveSourcePool）：果蔬来源 → 按 原材料+地块 合池。
        List<ProductInhouse> srcPool = resolveSourcePool(src);
        requirePoolEnough(srcPool, bo.getProductWeight());
        checkVegMaterialIfConfigured(product, bo.getProductWeight());
        // Step 3：入库库位（前端收银台不采集，可空 → 默认取产品配置库位/首个可用库位兜底）
        Long locationId = resolveLocationId(bo.getLocationId(), product);
        // D-2：目标库位盘点锁定中 → 拒绝入库（与 burn/mat-flow 同范式后端双保险）
        stockCheckService.assertLocationUnlocked(locationId);

        // Step 4：INSERT product_production
        ProductProduction p = new ProductProduction();
        p.setProduceDate(java.sql.Date.valueOf(LocalDate.now()));
        p.setProduceNo(generateProduceNo(product.getBelongType()));
        p.setProductId(product.getId());
        p.setProductName(resolveProductionName(product));
        p.setProductType(product.getProductType() != null ? product.getProductType() : 1);
        p.setProductUnit(product.getProductUnit());
        // 规格恒取产品主数据：它是产品属性，不是打包时的可填项。曾经放行客户端传值，现场表现为
        // 打包工在「规格」框里顺手打一个数，整批不同产品全被写成同一个值（生产实测：9/2 晚整批 500g/份、
        // 9/3 晚整批 250g/份），把甲方维护好的规格无声覆盖，还会漏到 C 端追溯扫码页。
        p.setProductSpec(product.getProductSpec());
        p.setPlotId(src.getPlotId());
        p.setProductSort(1);
        p.setProductWeight(bo.getProductWeight());
        p.setProduceQuantity(bo.getProductWeight()); // D10 hotfix: SHIP 流水 changeNum 用
        p.setStoreId(bo.getStoreId());
        p.setProduceTime(now);
        p.setIsDeliveryCheck(YN_NO);
        p.setIsArrivalConfirm(YN_NO);
        // row161/162：原材料溯源列后端自动回填（前端 bo 从不传 material_id/material_consume，旧写法恒 NULL）。
        // material_id = 来源 inhouse 产品 id（=领用进 inhouse 的原料 productId）；material_consume = 本次消耗重量（=打包重量）。
        fillMaterialTrace(p, src, bo.getProductWeight());
        p.setProduceLocation(locationId);
        p.setPackStatus(PACK_STATUS_PACKED);
        p.setDeliverDest(bo.getDeliverDest());
        p.setProofOssIds(bo.getProofOssIds());
        p.setRemark(bo.getRemark());
        // R161：果蔬按份下单，1 次打包 = 抵 1 份需求（与 resolveDemandDeductQty 恒 1 同源）
        p.setDemandDeductQty(demandDeductQtyOf(p.getProductUnit(), bo.getProductWeight()));
        baseMapper.insert(p);

        // row42：生产产品不入库（仓库按门店需求打包 → 直送发货月台 → 门店，不进 location_stock / 不写 pack_in 入库流水）。
        // row60：来源原材料按「原材料 + 地块」池 FIFO 跨行扣（单行用尽软删该行，续扣下一行），不再只认单条。
        consumePoolFifo(srcPool, bo.getProductWeight());

        // Step 8：生成追溯码回填 + 写 in_stock 事件（TRC-CORE-001）
        fillTraceCode(p, src.getEarNo(), src.getPlotId());

        // Step 9：履约门店需求（需求 C）。发送位置=礼盒 → 该成品是礼盒组件（预留给礼盒打包消耗、不进发货
        // 月台），不扣门店直接需求、不强制选门店；其余（发货月台）= 直接履约，须选门店 + 打包即扣需求（发货不再扣）。
        // 扣减量按需求单位口径（果蔬份-单位：1 次打包 = 1 份，与重量无关）。
        fulfillDirectDemandOnPack(product.getId(), bo.getStoreId(),
            resolveDemandDeductQty(product, bo.getProductWeight()), bo.getDeliverDest());

        log.info("[WMS-PACK-001] veg pack done id={} produceNo={} weight={} traceCode={}",
            p.getId(), p.getProduceNo(), bo.getProductWeight(), p.getTraceCode());
        return p.getId();
    }

    /**
     * 礼盒打包（礼盒为独立成品）：打 N 盒只产出 N 盒礼盒成品 + 扣门店礼盒需求，不查/不消耗任何组件（BOM）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submitGiftPack(GiftPackBo bo) {
        Long userId = currentUserIdSafe();
        Date now = new Date();

        // Step 1：校验礼盒 SKU 存在 + 是礼盒（belong_type=gift_box；djs_product_type 已废弃 3，礼盒走 type=1 自产）
        ProductInfo giftBoxProduct = requireDeliveryProduct(bo.getGiftBoxProductId());
        if (!BELONG_TYPE_GIFT_BOX.equals(giftBoxProduct.getBelongType())) {
            throw new ServiceException("产品不是礼盒类型（belong_type != gift_box）：" + bo.getGiftBoxProductId());
        }
        // 入库库位（前端收银台不采集，可空 → 默认取礼盒产品配置库位/首个可用库位兜底）
        Long locationId = resolveLocationId(bo.getLocationId(), giftBoxProduct);
        // D-2：目标库位盘点锁定中 → 拒绝入库
        stockCheckService.assertLocationUnlocked(locationId);

        // Step 2：INSERT product_production（礼盒主记录）
        BigDecimal giftWeight = new BigDecimal(bo.getPackBoxCount());
        ProductProduction p = new ProductProduction();
        p.setProduceDate(java.sql.Date.valueOf(LocalDate.now()));
        p.setProduceNo(generateProduceNo(giftBoxProduct.getBelongType()));
        p.setProductId(giftBoxProduct.getId());
        p.setProductName(resolveProductionName(giftBoxProduct));
        // 产出记录沿用礼盒源产品的 product_type（礼盒走 type=1 自产；djs_product_type 已废弃 3）
        p.setProductType(giftBoxProduct.getProductType() != null ? giftBoxProduct.getProductType() : 1);
        p.setProductUnit(StringUtils.isNotBlank(giftBoxProduct.getProductUnit())
            ? giftBoxProduct.getProductUnit() : "盒");
        p.setProductSpec(giftBoxProduct.getProductSpec());
        p.setProductSort(1);
        p.setProductWeight(giftWeight);
        p.setProduceQuantity(giftWeight); // D10 hotfix: SHIP 流水 changeNum 用
        p.setStoreId(bo.getStoreId());
        p.setProduceTime(now);
        p.setIsDeliveryCheck(YN_NO);
        p.setIsArrivalConfirm(YN_NO);
        p.setProduceLocation(locationId);
        p.setPackStatus(PACK_STATUS_PACKED);
        p.setDeliverDest(bo.getDeliverDest());
        p.setProofOssIds(bo.getProofOssIds());
        p.setRemark(bo.getRemark());
        // R161：礼盒一次打包只落 1 条记录却抵 N 盒 —— 到店量按盒数算，
        // 数条数会把「已全额送到」误判成「部分到店」。
        p.setDemandDeductQty(giftWeight);
        baseMapper.insert(p);

        // row42：生产产品不入库（礼盒打包成品直送发货月台，不进 location_stock / 不写入库流水）。

        // 生成追溯码回填 + 写 in_stock 事件（TRC-CORE-001）；礼盒无 earNo / plotId
        fillTraceCode(p, null, null);

        // 打包即扣需求（需求 C）——礼盒 storeId 可空，helper 内对 null 安全跳过
        deductDemandOnPack(giftBoxProduct.getId(), bo.getStoreId(), giftWeight);

        log.info("[WMS-PACK-001] gift pack done id={} produceNo={} packBoxCount={} traceCode={}",
            p.getId(), p.getProduceNo(), bo.getPackBoxCount(), p.getTraceCode());
        return p.getId();
    }

    /**
     * 干货打包（肉品打包 / 其他产品打包共用此口）。
     *
     * <h4>两种计量模式（V6 row47 起分支互斥，不做「既 1 条又 N 条」的兼容逻辑）</h4>
     * <ul>
     *   <li><b>重量模式</b>（成品单位 = KG，或前端未回传 {@code packQuantity} 的入口：肉品页 / mp / 老客户端）：
     *       录入的是重量，一次提交 = <b>1 条</b> {@code product_production}，{@code product_weight} = 本次称重。</li>
     *   <li><b>打包量模式</b>（成品单位非 KG 且前端回传 {@code packQuantity}=N）：录入的是<b>份数</b>，
     *       一次提交 = <b>N 条</b> {@code product_production}，每条原材料消耗固定 = 每份计量规则
     *       （= 总消耗 ÷ N），各自一个 produce_no。见 {@link #resolveDryProductionSplitCount}。</li>
     * </ul>
     *
     * <p>拆行<b>不改变任何总量</b>：Σ 每条 product_weight / material_consume ≡ 提交的总消耗，
     * 来源 inhouse 按总量一次性扣减，门店需求按 N 份一次性扣减（不是每条各扣 N）。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submitDryPack(DryPackBo bo) {
        return submitDryPackInternal(bo, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submitCutStorePack(DryPackBo bo) {
        return submitDryPackInternal(bo, true);
    }

    private Long submitDryPackInternal(DryPackBo bo, boolean cutStore) {
        Long userId = currentUserIdSafe();
        Date now = new Date();

        ProductInhouse src = requireActiveInhouse(bo.getSourceInhouseId());
        ProductInfo product = requireDeliveryProduct(bo.getProductId());
        List<DemandManage> todayDemands = List.of();
        if (cutStore) {
            if (!BELONG_TYPE_PORK.equals(product.getBelongType()) || !Integer.valueOf(1).equals(product.getProductAttr())
                || !Integer.valueOf(1).equals(product.getIsMaterialSold()) || !Integer.valueOf(0).equals(product.getProductStatus())
                || !java.util.Objects.equals(product.getProductMaterial(), src.getProductId())
                || !java.util.Objects.equals(src.getMaterialId(), src.getProductId())
                || bo.getStoreId() == null || !"platform".equals(bo.getDeliverDest())) {
                throw new ServiceException("所选生产产品不支持该原材料外售，请刷新后重选");
            }
            todayDemands = demandManageMapper.selectUncompletedDemands(product.getId(), bo.getStoreId()).stream()
                .filter(d -> d.getDemandDate() != null && !d.getDemandDate().isBefore(LocalDate.now(PACK_TODAY_ZONE)) && rowRemain(d).signum() > 0).toList();
            if (todayDemands.isEmpty()) {
                throw new ServiceException("所选门店没有该产品今日及以后的未满足需求，请刷新后重选");
            }
        }
        // 实称对打包计量规则的校验（下限硬拒 / 超 3% 可确认继续）：肉品无条件套用；
        // 其他产品（egg/dry_good/other）按甲方 V6 row45 口径补齐 —— 仅「原材料单位 = KG 的重量模式」才套，
        // 打包量 / 份数模式录的是件数不是重量，套上必误判（详见 isOtherPackKgMeasureMode）。
        if (cutStore && isKgUnit(product.getProductUnit())) {
            BigDecimal remainingWeight = todayDemands.stream().map(ProductProductionServiceImpl::rowRemain)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            validateMeasuredWeight(remainingWeight, bo.getProductWeight(), bo.getAllowOverMeasure(), "门店今日及以后剩余需求");
        } else if (BELONG_TYPE_PORK.equals(product.getBelongType())
            || isOtherPackKgMeasureMode(product, src, bo)) {
            validatePackMeasureRule(product, bo.getProductWeight(), bo.getAllowOverMeasure());
        }
        // row32：肉品打包(有耳号)库存判定按「同原材料(product_id)+同耳号」今日领用来源池**总重量**，
        // 而非单条领用行余量——分多次领用=多条 inhouse 行(单条最大3kg但总领8kg),打包3001g按池总重放行、FIFO 跨行扣减。
        // row60：无耳号也按池，但**池键按来源业态分岔**（见 resolveSourcePool），不能一刀切成「同原材料」——
        // 本方法同时服务肉品打包页与其他产品打包页：
        //   · 猪肉来源（含前端「无耳号」哨兵：外购/无耳标猪肉）→ 池带 ear_no 匹配（无耳号则 ear_no IS NULL）
        //     + material_id 非空，与 listSourceForMeat / wipStockMap per-ear 同口径。一刀切成「同原材料」
        //     会跨耳号吃别的猪的肉、并吃掉未领用的燎毛白条（material_id 空）。
        //   · egg/dry_good/other 来源 → 池按原材料（该页无地块/耳号选择器，卡片「领用剩余重量」本就按原材料
        //     跨行求和；旧的单条口径会复现 row60 那个「显示够、提交说不够」，因为 resolveAutoSource
        //     只挑余量最大的一条）。
        List<ProductInhouse> srcPool = cutStore ? List.of(src) : resolveSourcePool(src);
        requirePoolEnough(srcPool, bo.getProductWeight());
        // 入库库位（前端收银台不采集，可空 → 默认取产品配置库位/首个可用库位兜底）
        Long locationId = resolveLocationId(bo.getLocationId(), product);
        // D-2：目标库位盘点锁定中 → 拒绝入库
        stockCheckService.assertLocationUnlocked(locationId);

        // V6 row47：打包量模式下「打包 N 份 = N 条产出记录，每条消耗固定 = 每份计量规则」。
        //
        // KG（重量模式）按「本次称重能扣满几行需求」拆：门店同一天分批下单会给同一产品落多行需求，
        // 而一条产出记录在出车清点时被绑死到<b>一行</b>需求（availableProductionWrapper 只认
        // demand_id IS NULL），所以扣满 N 行却只落 1 条记录时，多出来的需求会过了出车闸却无货可选、
        // 卡在车边。拆行让「产出记录数 ≡ 扣满的需求行数」，两边守恒。
        // 无匹配需求 / 礼盒 / 非 KG 未回传打包量 → 恒 1 条，行为与拆行前一致。
        List<DemandManage> kgDemandRows = cutStore && isKgUnit(product.getProductUnit())
            ? planKgDemandRows(product, bo.getStoreId(), bo.getProductWeight(), bo.getDeliverDest(), todayDemands)
            : planKgDemandRows(product, bo.getStoreId(), bo.getProductWeight(), bo.getDeliverDest());
        int splitCount = kgDemandRows.isEmpty()
            ? resolveDryProductionSplitCount(product, bo)
            : kgDemandRows.size();
        List<BigDecimal> perRecordConsume = kgDemandRows.isEmpty()
            ? splitConsumeEvenly(bo.getProductWeight(), splitCount)
            : splitByDemandRows(bo.getProductWeight(), kgDemandRows);

        List<ProductProduction> saved = new java.util.ArrayList<>(splitCount);
        for (BigDecimal consume : perRecordConsume) {
            ProductProduction p = new ProductProduction();
            p.setProduceDate(java.sql.Date.valueOf(LocalDate.now()));
            // 每条产出记录各自取号：produce_no 有 UNIQUE(tenant_id, produce_no, del_unique)，
            // 且甲方要的就是「每一份都是单独一条记录」——共用一个号既撞唯一键也失去逐份可查性。
            p.setProduceNo(generateProduceNo(product.getBelongType()));
            p.setProductId(product.getId());
            p.setProductName(resolveProductionName(product));
            p.setProductType(product.getProductType() != null ? product.getProductType() : 1);
            p.setProductUnit(StringUtils.isNotBlank(product.getProductUnit()) ? product.getProductUnit() : bo.getProductUnit());
            // 规格恒取产品主数据，理由同 submitVegPack：打包页不该让工人手填产品属性。
            p.setProductSpec(product.getProductSpec());
            p.setEarNo(src.getEarNo());
            if (cutStore) {
                // 白条分割门店需求：整猪领用的分割单没有白条流水号，靠 white_bar_id 标记来源白条（猪肉日分割出库统计按它认行）
                p.setWhiteBarNo(src.getWhiteBarNo());
                p.setWhiteBarId(bo.getWhiteBarId());
            }
            p.setProductSort(1);
            p.setProductWeight(consume);
            p.setProduceQuantity(consume); // D10 hotfix: SHIP 流水 changeNum 用
            p.setStoreId(bo.getStoreId());
            p.setProduceTime(now);
            p.setIsDeliveryCheck(YN_NO);
            p.setIsArrivalConfirm(YN_NO);
            // row161/162：原材料溯源列后端自动回填（来源 inhouse 产品 id + 本条消耗量）。
            fillMaterialTrace(p, src, consume);
            p.setProduceLocation(locationId);
            p.setPackStatus(PACK_STATUS_PACKED);
            p.setDeliverDest(bo.getDeliverDest());
            p.setProofOssIds(bo.getProofOssIds());
            p.setRemark(bo.getRemark());
            // R161：KG 计量一条记录抵 consume kg（拆行后与 deductKgPlannedRows 逐行对应）；
            // 非 KG 已按 packQuantity 拆成 N 条，每条抵 1 件。
            p.setDemandDeductQty(demandDeductQtyOf(p.getProductUnit(), consume));
            baseMapper.insert(p);
            saved.add(p);
        }

        // row42：生产产品不入库（直送发货月台，不进 location_stock / 不写入库流水）。
        // row32/row60：一律按来源池 FIFO 跨行扣减总重（有耳号=同原材料+同耳号池，无耳号=同原材料池）。
        // ⚠️ 拆行只拆「产出记录」，来源消耗仍按**本次总量**一次性扣（Σ perRecordConsume ≡ productWeight）。
        consumePoolFifo(srcPool, bo.getProductWeight());

        // 肉品打包原材料库存校验 + 扣减（猪肉全闭环 Part I P8）：
        // 仅 belong_type=pork 且目标产品配了 product_material（关联原材料）时校验，
        // 生产重量 > 原材料库存 → 抛 ServiceException（前端弹窗禁止）。未配 product_material 降级跳过（不阻塞）。
        // 分支隔离：仅 pork + 配料命中，干货/果蔬/其他 dry 打包现状不受影响。
        deductPorkMaterialIfConfigured(product, bo.getProductWeight(), userId, now);

        // 生成追溯码回填 + 写 in_stock 事件（TRC-CORE-001）：逐条生成（一条产出记录一个追溯码）。
        // 其他产品（egg/dry_good/other）在 fillTraceCode 内部直接 return（Kevin 2026-06-26：非追溯业态不生码），
        // 故 row47 拆出的 N 条实际不产码；肉品恒 splitCount=1，行为不变。
        for (ProductProduction p : saved) {
            fillTraceCode(p, src.getEarNo(), src.getPlotId());
        }

        // 履约门店需求（需求 C）——肉品/干货/其他打包均走此口。发送位置=礼盒 → 礼盒组件，不扣门店直接需求；
        // 其余（发货月台）= 直接履约，须选门店 + 打包即扣需求（发货不再扣）。
        // ⚠️ 整批只调一次（不在上面的产出记录循环里），否则 N 条记录各扣 N 份 = 超扣 N² 倍。
        // 按产品单位分流：
        //   · KG（散装 kg 等）：扣满上面 planKgDemandRows 规划好的那几行（每行按其剩余量扣满至 COMPLETED），
        //     行数与本次产出记录数一一对应（客户规则：KG 产品一次称重 ≥ 需求即满足整单，只能重不能少，
        //     Kevin 2026-07-21）。
        //   · 非 KG（枚/份/盒等）：扣减量 = 前端回传的「打包量」packQuantity（甲方 2026-08-06 V6 row34：
        //     录入 4 枚就扣 4 枚需求）；未回传 packQuantity 的入口（重量模式 / 肉品页 / 老客户端）
        //     回落原口径「一次打包 = 扣 1 份」，行为不变。
        if (isKgUnit(product.getProductUnit())) {
            deductKgPlannedRows(kgDemandRows, product.getId(), bo.getStoreId(), bo.getProductWeight());
        } else if (cutStore) {
            deductDemandRows(product.getId(), bo.getStoreId(), BigDecimal.ONE, todayDemands);
        } else {
            fulfillDirectDemandOnPack(product.getId(), bo.getStoreId(),
                resolveDryDemandDeductQty(product, bo.getPackQuantity()), bo.getDeliverDest());
        }

        ProductProduction first = saved.get(0);
        log.info("[WMS-PACK-001] dry pack done firstId={} produceNo={} records={} totalWeight={} perRecord={} unit={} traceCode={}",
            first.getId(), first.getProduceNo(), splitCount, bo.getProductWeight(),
            perRecordConsume.get(0), bo.getProductUnit(), first.getTraceCode());
        // 返回首条产出记录 id：admin 提交结果（追溯码打印弹框）与 mp 都按单 id 消费，拆行不改契约。
        return first.getId();
    }

    /**
     * 「其他产品打包」是否要套用打包计量规则校验（甲方 V6 row47：
     * 「当产品的原材料单位是KG时，其生产产品有计量规则时，在打包时判断逻辑和果蔬产品一致，
     * 低于计量不能打包，高于3%时进行提醒」）。
     *
     * <p>两个前提<b>同时</b>成立才校验：</p>
     * <ol>
     *   <li>业态 ∈ {@link #BELONG_TYPES_OTHER_PACK}（egg / dry_good / other）；
     *       pork 走上游无条件分支、white_bar / vegetable 不走本方法。</li>
     *   <li><b>原材料单位是 KG</b> —— 判据用 {@link #isKgUnit}（kg / 公斤），<b>不</b>用「重量制单位」这种宽口径。
     *       原因：{@code material_num} 的量纲是 <b>kg</b>，而只有 kg 原料的录入值提交上来才是 kg
     *       （admin 的 g→kg 换算只在原料单位为 kg 时生效，mp 的单位选择器也只给 kg）；
     *       若把 {@code g / 克} 原料也算进来，就会拿「克数」去比「kg 规则」，每次打包都被判成
     *       「低于规则重量」硬拒，直接卡死打包台。</li>
     * </ol>
     *
     * <p>另外显式排除<b>打包量 / 份数模式</b>（前端回传了 {@code packQuantity}）：那种模式下
     * {@code productWeight} 是「份数 × 每份规格」的件数总量，不是单包实称。正常客户端下
     * 「原料单位 = KG」必然走重量模式（不会回传 packQuantity），这一条是防手改请求的兜底，
     * 同时把 row45 / row47 两条分支钉成互斥。</p>
     *
     * <p>前提②「配了计量规则」由 {@link #validatePackMeasureRule} 内部兜住
     * （{@code material_num} 为空 / ≤0 直接 return，不校验）。</p>
     */
    private boolean isOtherPackKgMeasureMode(ProductInfo product, ProductInhouse src, DryPackBo bo) {
        if (!BELONG_TYPES_OTHER_PACK.contains(product.getBelongType())) {
            return false;
        }
        if (bo.getPackQuantity() != null && bo.getPackQuantity().signum() > 0) {
            return false;
        }
        return isKgUnit(resolveMaterialUnit(src, bo));
    }

    /**
     * 本次打包的「原材料单位」——口径与 admin 打包页 {@code rawUnitOfSelected} 一致：
     * 优先取来源 {@code product_inhouse}（= 物资领用进来的那行原料）自身单位，缺失时回落前端回传的录入单位。
     */
    private String resolveMaterialUnit(ProductInhouse src, DryPackBo bo) {
        if (src != null && StringUtils.isNotBlank(src.getProductUnit())) {
            return src.getProductUnit();
        }
        return bo.getProductUnit();
    }

    /**
     * 本次干货打包应落几条 {@code product_production}（甲方 V6 row47）。
     *
     * <p>甲方原话：「当单位不是KG时，显示的是打包量……输入了2，代表打包了2份，在生产的时候，应该生成两条记录，
     * 每条记录的原材料消耗是计量规则……应该是每一份都是单独一条记录，原材料消耗数据是固定的。」</p>
     *
     * <ul>
     *   <li>成品单位 = KG（重量模式）→ 恒 <b>1</b> 条。<b>注意本方法只在 KG 没规划出需求行时才被调用</b>
     *       （无匹配需求 / 礼盒）—— 规划出了行就按行数拆，见 {@link #planKgDemandRows}。</li>
     *   <li>未回传 {@code packQuantity}（mp / 肉品页 / 老客户端）→ 恒 <b>1</b> 条，行为与拆行前一致。</li>
     *   <li>其余（打包量模式）→ {@code packQuantity} 条。打包量必须是<b>整数份</b>
     *       （前端数字键盘已限 0 位小数），非整数直接拒——半份产品不存在，落库会产出「0.5 条记录」这种无解语义。</li>
     * </ul>
     */
    private int resolveDryProductionSplitCount(ProductInfo product, DryPackBo bo) {
        if (isKgUnit(product.getProductUnit())) {
            return 1;
        }
        BigDecimal qty = bo.getPackQuantity();
        if (qty == null || qty.signum() <= 0) {
            return 1;
        }
        if (qty.stripTrailingZeros().scale() > 0) {
            throw new ServiceException("打包量必须是整数份：当前 " + qty.stripTrailingZeros().toPlainString());
        }
        if (qty.compareTo(BigDecimal.valueOf(MAX_DRY_PACK_SPLIT)) > 0) {
            throw new ServiceException("单次打包量过大（" + qty.stripTrailingZeros().toPlainString()
                + " 份），一次最多 " + MAX_DRY_PACK_SPLIT + " 份，请分批打包");
        }
        return qty.intValueExact();
    }

    /**
     * 把本次打包的原材料总消耗量拆成 {@code n} 份「每份固定消耗」（V6 row47）。
     *
     * <p>打包量模式下前端提交的 {@code total} = 份数 × 每份计量规则，故 {@code total ÷ n} 恰好还原出
     * 每份计量规则、n 条完全相同（甲方要的「原材料消耗数据是固定的」）。除不尽（老客户端 / 手改请求）时
     * 把尾差全部落到最后一条，保证 <b>Σ 每条消耗 ≡ total</b> —— 拆行绝不能改变原材料总扣减量。</p>
     *
     * @param total 本次打包的原材料总消耗量（{@code DryPackBo.productWeight}）
     * @param n     产出记录条数（≥1）
     */
    private static List<BigDecimal> splitConsumeEvenly(BigDecimal total, int n) {
        if (n <= 1) {
            // singletonList 而非 List.of：允许 total 为 null（BO 有 @NotNull 兜住，此处不再多抛一次 NPE）
            return java.util.Collections.singletonList(total);
        }
        BigDecimal per = total.divide(BigDecimal.valueOf(n), PRODUCTION_WEIGHT_SCALE, java.math.RoundingMode.DOWN);
        List<BigDecimal> parts = new java.util.ArrayList<>(n);
        BigDecimal allocated = BigDecimal.ZERO;
        for (int i = 0; i < n - 1; i++) {
            parts.add(per);
            allocated = allocated.add(per);
        }
        parts.add(total.subtract(allocated));
        return parts;
    }

    /**
     * KG 打包按需求行拆产出记录时，每条记录的重量：第 i 条 = 第 i 行需求的剩余量。
     *
     * <p>富余（本次称重减去各行剩余量之和，KG「只能重不能少」必然 ≥ 0）全部落到<b>最后一条</b>，
     * 保证 <b>Σ 每条重量 ≡ 本次称重</b> —— 拆行绝不能改变来源池的总消耗量，也不能凭空造重量。
     * 落最后一条而不是均摊：前面几条的重量恰好等于对应需求行的量，出车清点时一条对一行、数字对得上。</p>
     *
     * @param total 本次称重（{@code DryPackBo.productWeight}）
     * @param rows  {@link #planKgDemandRows} 规划出的需求行（非空）
     */
    static List<BigDecimal> splitByDemandRows(BigDecimal total, List<DemandManage> rows) {
        List<BigDecimal> parts = new java.util.ArrayList<>(rows.size());
        BigDecimal allocated = BigDecimal.ZERO;
        for (int i = 0; i < rows.size() - 1; i++) {
            BigDecimal take = rowRemain(rows.get(i));
            parts.add(take);
            allocated = allocated.add(take);
        }
        parts.add(total.subtract(allocated));
        return parts;
    }

    /**
     * 芹菜按重量打包（无规格）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submitCeleryPack(CeleryPackBo bo) {
        Long userId = currentUserIdSafe();
        Date now = new Date();

        ProductInhouse src = requireActiveInhouse(bo.getSourceInhouseId());
        ProductInfo product = requireDeliveryProduct(bo.getProductId());
        // 芹菜页的产品选择器与蔬菜打包页同一集合（都按 belong_type='vegetable' 拉），
        // 所以配了 material_num 的果蔬 SKU 从这里也能选到 —— 不校验就成了绕开
        // 「实称不得低于规则重量」的口子。真芹菜 SKU 不配 material_num，校验直接跳过、零影响。
        validatePackMeasureRule(product, bo.getProductWeight(), bo.getAllowOverMeasure());
        // row60：与果蔬打包同池口径（芹菜来源 listSourceForCelery 就是 listSourceForVeg 的镜像）——
        // 按「同原材料 + 同地块」今日领用池总重判定，不分库位。
        List<ProductInhouse> srcPool = resolveSourcePool(src);
        requirePoolEnough(srcPool, bo.getProductWeight());
        requireLocation(bo.getLocationId());
        // D-2：目标库位盘点锁定中 → 拒绝入库
        stockCheckService.assertLocationUnlocked(bo.getLocationId());

        ProductProduction p = new ProductProduction();
        p.setProduceDate(java.sql.Date.valueOf(LocalDate.now()));
        p.setProduceNo(generateProduceNo(product.getBelongType()));
        p.setProductId(product.getId());
        p.setProductName(resolveProductionName(product));
        p.setProductType(product.getProductType() != null ? product.getProductType() : 1);
        p.setProductUnit(StringUtils.isNotBlank(product.getProductUnit())
            ? product.getProductUnit() : "kg");
        p.setProductSpec("按重量");
        p.setPlotId(src.getPlotId());
        p.setProductSort(1);
        p.setProductWeight(bo.getProductWeight());
        p.setProduceQuantity(bo.getProductWeight()); // D10 hotfix: SHIP 流水 changeNum 用
        p.setStoreId(bo.getStoreId());
        p.setProduceTime(now);
        p.setIsDeliveryCheck(YN_NO);
        p.setIsArrivalConfirm(YN_NO);
        // row161/162：原材料溯源列后端自动回填（来源 inhouse 产品 id + 本次消耗重量）。
        fillMaterialTrace(p, src, bo.getProductWeight());
        p.setProduceLocation(bo.getLocationId());
        p.setPackStatus(PACK_STATUS_PACKED);
        p.setProofOssIds(bo.getProofOssIds());
        p.setRemark(bo.getRemark());
        // R161：芹菜按份下单，1 次打包 = 抵 1 份需求
        p.setDemandDeductQty(demandDeductQtyOf(p.getProductUnit(), bo.getProductWeight()));
        baseMapper.insert(p);

        // row42：生产产品不入库（直送发货月台，不进 location_stock / 不写入库流水）。
        // row60：按「原材料 + 地块」池 FIFO 跨行扣。
        consumePoolFifo(srcPool, bo.getProductWeight());

        // 生成追溯码回填 + 写 in_stock 事件（TRC-CORE-001）；芹菜无 earNo
        fillTraceCode(p, null, src.getPlotId());

        // 打包即扣需求（需求 C）——按门店最早未完成需求扣减（发货不再扣）。芹菜打包无礼盒发送位置、恒直接履约。
        // 扣减量按需求单位口径（份-单位：1 次打包 = 1 份）。
        deductDemandOnPack(product.getId(), bo.getStoreId(), resolveDemandDeductQty(product, bo.getProductWeight()));

        log.info("[WMS-PACK-001] celery pack done id={} produceNo={} weight={} traceCode={}",
            p.getId(), p.getProduceNo(), bo.getProductWeight(), p.getTraceCode());
        return p.getId();
    }

    /**
     * 白条/猪肉出库(发货领用)（WMS-WHITEBAR-SHIP-001）。
     *
     * <p>把白条整只(燎毛产)/猪肉部位(分割产)的 inhouse 出库为 product_production（前缀 B=白条/Z=猪肉）。
     * 区别于 4 个打包口：<b>不选目标发货 SKU</b> —— 直接用来源 inhouse 自身 product_id（白条整只/半只
     * SKU is_delivery=0 是燎毛过程态，出库即发货，shipment 靠 product_info.belong_type 匹配非 is_delivery，
     * 故不走 requireDeliveryProduct）。store_id 工人指定（猪只指定门店），可空（清点时绑定）。
     * 复用 submitDryPack 收尾范式：consumeInhouse + fillTraceCode（row42：生产产品不入库，不写 pack_in
     * 流水、不进 location_stock，发货 ship_out 才出账）。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Long submitWhiteBarOut(WhiteBarOutBo bo) {
        Long userId = currentUserIdSafe();
        Date now = new Date();
        // D-0147 ③：领用称重页另带秤读数（成对 + 称重 − 去皮 = 出库重量），先于任何写库校验
        ScaleReading reading = ScaleReading.of(bo.getGrossWeight(), bo.getTareWeight(), bo.getProductWeight());

        ProductInhouse src = requireLockedWhiteBarOutSource(bo.getSourceInhouseId());
        ProductInfo product = productInfoMapper.selectById(src.getProductId());
        if (product == null) {
            throw new ServiceException("来源产品主数据不存在：" + src.getProductId());
        }
        String belongType = product.getBelongType();
        if (!BELONG_TYPE_WHITE_BAR.equals(belongType) && !BELONG_TYPE_PORK.equals(belongType)) {
            throw new ServiceException("出库发货仅限白条/猪肉，当前来源业态=" + belongType);
        }
        // 发货月台出库即发往某门店：校验门店存在（BO 已 @NotNull 兜空，此处兜「门店已删/不存在」）
        Store store = storeMapper.selectById(bo.getStoreId());
        if (store == null) {
            throw new ServiceException("发货门店不存在或已删除：" + bo.getStoreId());
        }
        List<DemandManage> whiteBarDemands = List.of();
        if (BELONG_TYPE_WHITE_BAR.equals(belongType)) {
            whiteBarDemands = demandManageMapper.selectUncompletedWhiteBarDemands(product.getId(), bo.getStoreId());
            BigDecimal remaining = whiteBarDemands.stream().map(ProductProductionServiceImpl::rowRemain)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (remaining.compareTo(BigDecimal.ONE) < 0) {
                throw new ServiceException("所选门店没有该白条产品的未满足需求，请刷新后重选");
            }
        }
        requireInhouseEnough(src, bo.getProductWeight());
        // D-2：来源 inhouse 所在库位盘点锁定中 → 拒绝出库（白条整只 inhouse 常无 locationId，
        // assertLocationUnlocked 对 null 安全跳过）
        stockCheckService.assertLocationUnlocked(src.getLocationId());

        ProductProduction p = new ProductProduction();
        p.setProduceDate(java.sql.Date.valueOf(LocalDate.now()));
        p.setProduceNo(generateProduceNo(belongType));
        p.setProductId(product.getId());
        p.setProductName(resolveProductionName(product));
        p.setProductType(product.getProductType() != null ? product.getProductType() : 1);
        p.setProductUnit(StringUtils.isNotBlank(product.getProductUnit()) ? product.getProductUnit() : "kg");
        p.setProductSpec(product.getProductSpec());
        p.setEarNo(src.getEarNo());
        p.setWhiteBarNo(src.getWhiteBarNo());
        // 外购 / 旧数据白条没有流水号，white_bar_id 仍能标记这是一条白条发门店记录
        p.setWhiteBarId(src.getWhiteBarId());
        p.setProductSort(1);
        p.setProductWeight(bo.getProductWeight());
        p.setProduceQuantity(bo.getProductWeight()); // D10 hotfix: SHIP 流水 changeNum 用
        p.setStoreId(bo.getStoreId());
        p.setProduceTime(now);
        p.setIsDeliveryCheck(YN_NO);
        p.setIsArrivalConfirm(YN_NO);
        p.setProduceLocation(src.getLocationId());
        p.setPackStatus(PACK_STATUS_PACKED);
        p.setProofOssIds(bo.getProofOssIds());
        p.setRemark(bo.getRemark());
        // R161：白条按头下单 = 抵 1 头；按 kg 计价的猪肉 = 抵本次出库重量
        p.setDemandDeductQty(BELONG_TYPE_WHITE_BAR.equals(belongType) ? BigDecimal.ONE
            : demandDeductQtyOf(p.getProductUnit(), bo.getProductWeight()));
        baseMapper.insert(p);

        // row42：生产产品不入库（直送发货月台，不进 location_stock / 不写入库流水）。
        // DENGBO row28：发货月台出库 = 整条产出行离库——称重出库 + 差额（产出重−称重）= 预冷损耗（下方
        // writePrecoolLossOnBarOut 已记）。按「整行重量」消耗软删，不留零头残行在「分割白条领用」列表
        //（原按称重量 bo.getProductWeight() 消耗，产出 80kg 称 78kg 会残 2kg pickup_status=0 卡）。
        consumeInhouse(src, src.getProductWeight());

        // P3（邓博 row13）：白条离白条库 = 白条出库。补白条库出库流水（去向=发货月台）+ 扣白条库存行
        // （P2 燎毛按 product_id+ear_no+burn_id 建的白条行）。修「白条库出库记录缺失致库存不准」。
        writeWhiteBarOutFlow(src, bo.getProductWeight(), STOCK_OUT_DEST_SHIP_DOCK, userId, reading);

        // bug5：发货月台出库漏记预冷损耗。补记预冷损耗（入白条库重 − 本次出库重，非负；为 0 时 record 自动跳过）。
        writePrecoolLossOnBarOut(src, bo.getProductWeight(), p.getId(), userId);

        // 发货月台领用回写 bar 出库基础数据（猪肉全闭环 Part I P6 + FIX-WMS-CUTPICKUP-SPLIT-001 按产出行）：
        // 本行已 consumeInhouse（满发=软删 / 部分=扣减）。白条按燎毛产出行处理——**发货一个半只不连坐整 bar**：
        //   · 该白条还有未领产出行 → 不转态，留 in_stock 让剩余半只继续可领/可分割（修「另一半凭空消失」）；
        //   · 全部处理完 + 有分割领用行 → 委托 cut service 推 pending_cut + 建整猪 cut_record；
        //   · 全部处理完 + 全发货（无分割行）→ 整 bar 转 ship_out（沿用原写回）。
        // affectedRows==0（bar 已不在 in_stock）→ 静默跳过，幂等。
        Long whiteBarId = src.getWhiteBarId();
        if (whiteBarId != null) {
            Long remaining = productInhouseMapper.selectCount(
                new LambdaQueryWrapper<ProductInhouse>()
                    .eq(ProductInhouse::getWhiteBarId, whiteBarId)
                    .and(w -> w.eq(ProductInhouse::getPickupStatus, 0).or().isNull(ProductInhouse::getPickupStatus)));
            if (remaining == null || remaining == 0) {
                Long cutRows = productInhouseMapper.selectCount(
                    new LambdaQueryWrapper<ProductInhouse>()
                        .eq(ProductInhouse::getWhiteBarId, whiteBarId)
                        .eq(ProductInhouse::getPickupStatus, 1));
                if (cutRows != null && cutRows > 0) {
                    // 尚有分割领用行 → cut service 收口（pending_cut + cut_record），不转 ship_out
                    Long cutRecordId = pigCutService.finalizeBarPickupIfComplete(whiteBarId, userId);
                    log.info("[WHITEBAR-SHIP-P6] bar 含分割领用行，发货后委托收口 barId={} cutRecordId={}", whiteBarId, cutRecordId);
                } else {
                    int barAffected = barInfoMapper.updateStatusToShipOut(whiteBarId, now, bo.getProductWeight(), userId);
                    log.info("[WHITEBAR-SHIP-P6] bar ship-out writeback barId={} affected={} (0=不在in_stock态,跳过)",
                        whiteBarId, barAffected);
                }
            } else {
                log.info("[WHITEBAR-SHIP-P6] bar 尚有未领产出行({})，发货不连坐整 bar，留 in_stock barId={}", remaining, whiteBarId);
            }
        }

        // row205（邓博 2026-07-05）：发货月台出库补记「白条领用表」cut_record（out_type=ship，领用即终态）。
        // 记出库位置 + 预冷损耗 + 排酸时长 + 目标门店/需求。白条引用本次实际履约候选的最早需求，
        // 与门店候选及扣减范围一致；猪肉仍沿用原有引用规则。分割统计只算 out_type='cut'，本行不计入。
        BarInfo shipBar = whiteBarId != null ? barInfoMapper.selectById(whiteBarId) : null;
        DemandManage shipDemand = BELONG_TYPE_WHITE_BAR.equals(belongType) ? whiteBarDemands.getFirst()
            : demandManageMapper.selectShipTargetDemand(product.getId(), bo.getStoreId());
        Long shipDemandId = shipDemand != null ? shipDemand.getId() : null;
        Long shipCutRecordId = pigCutService.insertOutRecord("ship", shipBar, src, bo.getProductWeight(),
            bo.getStoreId(), shipDemandId, userId, null);
        log.info("[WHITEBAR-SHIP-OUT-RECORD] ship cut_record id={} storeId={} demandId={}",
            shipCutRecordId, bo.getStoreId(), shipDemandId);

        // 生成追溯码回填 + 写 in_stock 事件（TRC-CORE-001 pork 链首个 genCode 入口）
        fillTraceCode(p, src.getEarNo(), null);

        // 白条/猪肉整只「出库即发货」= 该门店需求的履约动作（白条无打包步骤）。需求 C 把需求扣减
        // 前移到履约源头：打包品在 submit*Pack 扣，白条在此出库扣；发货确认（CROSS-FLOW-003）不再扣，
        // 三者互斥不双扣。store_id 上方已校验门店存在（必填）。扣减量按需求单位口径
        // （白条整只=只-单位 → 1 次出库 = 1 只；按重量白条/猪肉 → 按重量）。
        if (BELONG_TYPE_WHITE_BAR.equals(belongType)) {
            // 使用提交前已验证的候选需求，原子上界守卫负责并发，不能在并发发满后悄悄跳过扣减。
            deductDemandRows(product.getId(), bo.getStoreId(), BigDecimal.ONE, whiteBarDemands);
        } else {
            deductDemandOnPack(product.getId(), bo.getStoreId(), resolveDemandDeductQty(product, bo.getProductWeight()));
        }

        log.info("[WMS-WHITEBAR-SHIP-001] white_bar/pork out done id={} produceNo={} belongType={} weight={} store={} traceCode={}",
            p.getId(), p.getProduceNo(), belongType, bo.getProductWeight(), bo.getStoreId(), p.getTraceCode());
        return p.getId();
    }

    /**
     * 白条/猪肉「仓库出库」（row17）。
     *
     * <p>白条领用页第 3 个出库位置「仓库出库」：把白条整只(燎毛产)/猪肉部位(分割产)的 inhouse 出库，
     * 但 <b>不发往门店</b>（区别于发货月台）、<b>不进分割</b>（区别于分割车间）。出库去向记
     * {@code bo.outDest}（字典 {@code djs_bar_out_dest}），出库方式=后台出库（记流水 remark）。
     * 复用 {@link #submitWhiteBarOut} 收尾范式（insertProduction + consumeInhouse + writeWhiteBarOutFlow +
     * 补预冷损耗 + fillTraceCode），但 <b>不校验门店、不扣门店需求、不回写 bar 状态机</b>
     * （bar 状态机转态口径待邓博确认，见 report 待确认项③）。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Long submitWarehouseOut(WarehouseOutBo bo) {
        Long userId = currentUserIdSafe();
        Date now = new Date();
        // D-0147 ③：领用称重页另带秤读数（成对 + 称重 − 去皮 = 出库重量），先于任何写库校验
        ScaleReading reading = ScaleReading.of(bo.getGrossWeight(), bo.getTareWeight(), bo.getProductWeight());

        ProductInhouse src = requireLockedWhiteBarOutSource(bo.getSourceInhouseId());
        ProductInfo product = productInfoMapper.selectById(src.getProductId());
        if (product == null) {
            throw new ServiceException("来源产品主数据不存在：" + src.getProductId());
        }
        String belongType = product.getBelongType();
        if (!BELONG_TYPE_WHITE_BAR.equals(belongType) && !BELONG_TYPE_PORK.equals(belongType)) {
            throw new ServiceException("仓库出库仅限白条/猪肉，当前来源业态=" + belongType);
        }
        requireInhouseEnough(src, bo.getProductWeight());
        // D-2：来源 inhouse 所在库位盘点锁定中 → 拒绝出库（白条整只 inhouse 常无 locationId，对 null 安全跳过）
        stockCheckService.assertLocationUnlocked(src.getLocationId());

        ProductProduction p = new ProductProduction();
        p.setProduceDate(java.sql.Date.valueOf(LocalDate.now()));
        p.setProduceNo(generateProduceNo(belongType));
        p.setProductId(product.getId());
        p.setProductName(resolveProductionName(product));
        p.setProductType(product.getProductType() != null ? product.getProductType() : 1);
        p.setProductUnit(StringUtils.isNotBlank(product.getProductUnit()) ? product.getProductUnit() : "kg");
        p.setProductSpec(product.getProductSpec());
        p.setEarNo(src.getEarNo());
        p.setWhiteBarNo(src.getWhiteBarNo());
        p.setProductSort(1);
        p.setProductWeight(bo.getProductWeight());
        p.setProduceQuantity(bo.getProductWeight());
        p.setProduceTime(now);
        p.setIsDeliveryCheck(YN_NO);
        p.setIsArrivalConfirm(YN_NO);
        p.setProduceLocation(src.getLocationId());
        p.setPackStatus(PACK_STATUS_PACKED);
        p.setProofOssIds(bo.getProofOssIds());
        // 发送位置=后台出库（V6 row115）：这批货是矿山/厨房/劲牌等单位直接来仓库拿走的，不发门店、拿走即终态。
        // 不打这个标它就只是一条 store_id 为空的产出行，发货月台按「同门店 OR 未绑门店」把它当通用件捞进
        // 门店可发清单——门店卡「生产量」多一件、满足率虚高，还能被出车发货发给门店。
        p.setDeliverDest(DELIVER_DEST_WAREHOUSE_OUT);
        // 出库方式=后台出库 + 出库去向记入备注（双语义落库口径待邓博确认，见 report 待确认项①）
        p.setRemark(buildWarehouseOutRemark(bo.getOutDest(), bo.getRemark()));
        // R161：后台出库不发门店、永远不会被绑到需求上（demand_id 恒 NULL），抵扣量记 0
        p.setDemandDeductQty(BigDecimal.ZERO);
        baseMapper.insert(p);

        // 消耗来源 inhouse。DENGBO row28：仓库出库同发货月台——整条产出行离库（称重出 + 差额=预冷损耗），
        // 按「整行重量」消耗软删，不留「产出重−称重」零头残行在「分割白条领用」列表。
        consumeInhouse(src, src.getProductWeight());

        // 白条离白条库 = 白条出库：写「白条出库」流水（去向=用户选的 outDest）+ 扣白条库存行（与发货月台同范式）
        writeWhiteBarOutFlow(src, bo.getProductWeight(), bo.getOutDest(), userId, reading);

        // bug5 同因：仓库出库同样补记预冷损耗（入白条库重 − 本次出库重，非负；为 0 时 record 自动跳过）
        writePrecoolLossOnBarOut(src, bo.getProductWeight(), p.getId(), userId);

        // 生成追溯码回填 + 写 in_stock 事件（与发货月台同）
        fillTraceCode(p, src.getEarNo(), null);

        // 仓库出库不发往门店，不扣门店需求（区别于发货月台的 deductDemandOnPack）。
        // 后台出库 = 终态（邓博 2026-07-02：矿山/厨房直接来仓库拿走，拿走即终结，不发货、不走门店逻辑）。
        // 沿发货月台同款收口（本行已 consumeInhouse）：该白条所有产出行处理完 → 有分割领用行则 cut 路径接管、
        // 不转终态；否则整 bar 转终态 cut_done + out_method=3（后台出库）。尚有未领行 → 不连坐整 bar，留 in_stock。
        Long whiteBarId = src.getWhiteBarId();
        if (whiteBarId != null) {
            Long remaining = productInhouseMapper.selectCount(
                new LambdaQueryWrapper<ProductInhouse>()
                    .eq(ProductInhouse::getWhiteBarId, whiteBarId)
                    .and(w -> w.eq(ProductInhouse::getPickupStatus, 0).or().isNull(ProductInhouse::getPickupStatus)));
            if (remaining == null || remaining == 0) {
                Long cutRows = productInhouseMapper.selectCount(
                    new LambdaQueryWrapper<ProductInhouse>()
                        .eq(ProductInhouse::getWhiteBarId, whiteBarId)
                        .eq(ProductInhouse::getPickupStatus, 1));
                if (cutRows != null && cutRows > 0) {
                    Long cutRecordId = pigCutService.finalizeBarPickupIfComplete(whiteBarId, userId);
                    log.info("[DENGBO-R17] warehouse-out bar 含分割领用行，交 cut 路径收口 barId={} cutRecordId={}", whiteBarId, cutRecordId);
                } else {
                    int barAffected = barInfoMapper.updateStatusToWarehouseOut(whiteBarId, now, bo.getProductWeight(), userId);
                    log.info("[DENGBO-R17] warehouse-out bar 转终态 cut_done(out_method=3) barId={} affected={}", whiteBarId, barAffected);
                }
            } else {
                log.info("[DENGBO-R17] warehouse-out bar 尚有未领产出行({})，不连坐整 bar，留 in_stock barId={}", remaining, whiteBarId);
            }
        }

        // row205（邓博 2026-07-05）：仓库出库补记「白条领用表」cut_record（out_type=warehouse，领用即终态）。
        // 记出库位置 + 预冷损耗 + 排酸时长；不发往门店（无 target_store_id/target_demand_id）。分割统计只算 out_type='cut'。
        // admin row2（邓博 2026-07-06）：把页面所选出库去向 bo.getOutDest() 落到 cut_record.out_dest。
        BarInfo whBar = whiteBarId != null ? barInfoMapper.selectById(whiteBarId) : null;
        Long whCutRecordId = pigCutService.insertOutRecord("warehouse", whBar, src, bo.getProductWeight(),
            null, null, userId, bo.getOutDest());
        log.info("[WAREHOUSE-OUT-RECORD] warehouse cut_record id={} outDest={}", whCutRecordId, bo.getOutDest());

        log.info("[DENGBO-R17] warehouse out done id={} produceNo={} belongType={} weight={} outDest={} traceCode={}",
            p.getId(), p.getProduceNo(), belongType, bo.getProductWeight(), bo.getOutDest(), p.getTraceCode());
        return p.getId();
    }

    /**
     * 拼「后台出库」+ 出库去向 + 用户备注 → product_production.remark（双语义落库口径待邓博确认）。
     */
    private String buildWarehouseOutRemark(String outDest, String userRemark) {
        StringBuilder sb = new StringBuilder("后台出库 去向=").append(StringUtils.isBlank(outDest) ? "-" : outDest);
        if (StringUtils.isNotBlank(userRemark)) {
            sb.append(" ").append(userRemark);
        }
        return sb.toString();
    }

    /**
     * 白条离白条库 → 写「白条出库」流水 + 扣 P2 燎毛按 {@code (product_id, ear_no, burn_id)} 建的白条库存行。
     *
     * <p>邓博 row13：白条无论去分割间还是发货月台，都要从白条库正常出库（修「白条库出库记录缺失致库存不准」）。
     * {@code dest} 区分去向（{@code ship_dock} 发货月台 / {@code bar_cut} 白条分割）。
     * {@code burn_id} 为空（外购 / 旧数据）→ 跳过库存行扣减、流水仍按 ear_no 写（优雅降级，不阻断领用）。
     * 邓博 row17：每个半只篮只能领用一次（inhouse pickup_status 乐观锁），领用扣重后篮内残量
     * （入库重 − 领用重）无后续业务消费 → 同事务清零并写 loss 流水（{@link #drainBarResidualToLossFlow}）。</p>
     */
    private void writeWhiteBarOutFlow(ProductInhouse src, BigDecimal weight, String dest, Long userId,
                                      ScaleReading reading) {
        Long warehouseId = src.getLocationId();
        Long drainedBasketId = null;
        if (StringUtils.isNotBlank(src.getWhiteBarNo())) {
            LocationStock barStock = locationStockMapper.selectOne(
                new LambdaQueryWrapper<LocationStock>()
                    .eq(LocationStock::getProductId, src.getProductId())
                    .eq(LocationStock::getWhiteBarNo, src.getWhiteBarNo())
                    .gt(LocationStock::getProductStock, BigDecimal.ZERO)
                    .orderByAsc(LocationStock::getId)
                    .last("LIMIT 1"));
            if (barStock != null) {
                int affected = locationStockMapper.deductStockById(barStock.getId(), weight, userId);
                if (affected == 0) {
                    throw new ServiceException("白条库存扣减失败（余量不足或已被并发领用）：white_bar_no="
                        + src.getWhiteBarNo() + " 本次出库 " + weight.stripTrailingZeros().toPlainString() + "kg");
                }
                if (warehouseId == null) {
                    warehouseId = barStock.getLocationId();
                }
                drainedBasketId = barStock.getId();
            }
        }
        if (warehouseId == null) {
            log.warn("白条出库流水缺库位（inhouse 与白条库存行均无 location_id）— inhouseId={} whiteBarNo={} earNo={}",
                src.getId(), src.getWhiteBarNo(), src.getEarNo());
        }
        StockFlow out = new StockFlow();
        Map<String, Object> ctx = new HashMap<>(2);
        ctx.put("ioCode", INOUT_OUT);
        out.setFlowNo(bizCodeGenerator.generate(BizCodeType.STOCK_FLOW_NO, ctx));
        out.setFlowDate(new Date());
        out.setProductId(src.getProductId());
        out.setWarehouseId(warehouseId);
        out.setInoutType(INOUT_OUT);
        out.setFlowType(FLOW_TYPE_CUT_OUT);
        out.setStockOutDest(dest);
        out.setChangeNum(weight.negate());
        out.setChangeQuantity(weight);
        if (reading != null) {
            out.setGrossWeight(reading.grossWeight());
            out.setTareWeight(reading.tareWeight());
        }
        out.setEarNo(src.getEarNo());
        out.setWhiteBarNo(src.getWhiteBarNo());
        out.setWhiteBarId(src.getWhiteBarId());
        out.setOperatorId(userId);
        stockFlowMapper.insert(out);
        if (drainedBasketId != null) {
            drainBarResidualToLossFlow(drainedBasketId, src.getProductId(), warehouseId,
                src.getEarNo(), src.getWhiteBarNo(), src.getWhiteBarId(), userId);
        }
    }

    /**
     * 白条篮残量转损耗出库（邓博 row17）：领用扣重后复读该篮余量（= 入库重 − 领用重），残量 > 0 →
     * 同事务二次扣减清零 + 写 {@code flow_type=loss} 出库流水留痕（防死残量永久躺在白条库存）。
     *
     * <p>仅白条篮（white_bar_no 命中的行）走本清零；耳号分割产出篮不适用。预冷损耗账
     * {@code t_warehouse_loss_flow} 由领用链路单独记（{@link #writePrecoolLossOnBarOut} /
     * cut 模块 writePickupPrecoolLoss），此处绝不写 loss_flow —— 再写 = 损耗总览双算。</p>
     */
    private void drainBarResidualToLossFlow(Long barStockId, Long productId, Long warehouseId,
                                            String earNo, String whiteBarNo, Long whiteBarId, Long userId) {
        LocationStock refreshed = locationStockMapper.selectById(barStockId);
        if (refreshed == null || refreshed.getProductStock() == null
            || refreshed.getProductStock().compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        BigDecimal residual = refreshed.getProductStock();
        int drained = locationStockMapper.deductStockById(barStockId, residual, userId);
        if (drained == 0) {
            // 本事务已持该篮行锁，理论不可达；防御性跳过（残量留待盘点），不阻断出库主链
            log.warn("白条篮残量清零失败 — stockId={} whiteBarNo={} residual={}", barStockId, whiteBarNo, residual);
            return;
        }
        StockFlow loss = new StockFlow();
        Map<String, Object> ctx = new HashMap<>(2);
        ctx.put("ioCode", INOUT_OUT);
        loss.setFlowNo(bizCodeGenerator.generate(BizCodeType.STOCK_FLOW_NO, ctx));
        loss.setFlowDate(new Date());
        loss.setProductId(productId);
        loss.setWarehouseId(warehouseId);
        loss.setInoutType(INOUT_OUT);
        loss.setFlowType(FLOW_TYPE_LOSS);
        loss.setChangeNum(residual.negate());
        loss.setChangeQuantity(residual);
        loss.setEarNo(earNo);
        loss.setWhiteBarNo(whiteBarNo);
        loss.setWhiteBarId(whiteBarId);
        loss.setOperatorId(userId);
        loss.setRemark("白条领用残量转损耗出库（入库重-领用重）");
        stockFlowMapper.insert(loss);
    }

    /**
     * 白条离白条库补记「预冷损耗」（bug5：发货月台 / 仓库出库出库时漏记预冷损耗）。
     *
     * <p>口径同 cut 模块 {@code PigCutRecordServiceImpl.writeCutLossFlows} 的 precool：
     * 预冷损耗 = 白条入白条库重（{@code src.productWeight}，该半只燎毛入库重）− 本次出库重（{@code outWeight}），
     * 非负钳制。{@code lossFlowService.record} 内部对 {@code lossWeight<=0} 自动跳过（无需调用方判断）。</p>
     *
     * @param src           来源白条 inhouse（含 productId / earNo / productWeight 入库重）
     * @param outWeight     本次出库重量
     * @param sourceBizId   来源单据 id（发货 / 仓库出库对应的 product_production.id）
     * @param userId        操作人
     */
    private void writePrecoolLossOnBarOut(ProductInhouse src, BigDecimal outWeight, Long sourceBizId, Long userId) {
        BigDecimal inWeight = src.getProductWeight() == null ? BigDecimal.ZERO : src.getProductWeight();
        BigDecimal precool = inWeight.subtract(outWeight == null ? BigDecimal.ZERO : outWeight).max(BigDecimal.ZERO);
        LossFlow loss = new LossFlow();
        loss.setLossType(LOSS_TYPE_PRECOOL);
        loss.setLossWeight(precool);
        loss.setProductId(src.getProductId());
        loss.setEarNo(src.getEarNo());
        loss.setOperatorId(userId);
        loss.setSourceBizType(LOSS_SOURCE_BIZ_WHITEBAR_OUT);
        loss.setSourceBizId(sourceBizId);
        lossFlowService.record(loss);
    }

    @Override
    public List<ProductProductionGroupVo> queryGroupList(ProductProductionQuery query) {
        String produceNo = query == null ? null : query.getProduceNo();
        String productName = query == null ? null : query.getProductName();
        String belongType = query == null ? null : query.getBelongType();
        List<String> belongTypes = query == null ? null : query.getBelongTypes();
        Integer productType = query == null ? null : query.getProductType();
        Date from = query == null ? null : query.getProduceDateFrom();
        Date to = query == null ? null : query.getProduceDateTo();
        Integer hasDamage = query == null ? null : query.getHasDamage();
        Long storeId = query == null ? null : query.getStoreId();
        // belongType / belongTypes（产品品类多选，R70 优先 IN，product_info 维度）/ productType（组内同值）/
        // productName(LIKE) 下推 mapper WHERE；hasDamage（是否存在损坏）作用于组维度，下推 mapper HAVING（row50）；
        // storeId（需求门店）先过滤生产记录与明日需求再分组（D-0230）。列表与导出同走本方法
        return baseMapper.selectProductionGroupList(produceNo, productName, belongType, belongTypes, productType, from, to,
            hasDamage, storeId);
    }

    @Override
    public TableDataInfo<ProductProductionGroupVo> queryGroupPageList(ProductProductionQuery query, PageQuery pageQuery) {
        List<ProductProductionGroupVo> all = queryGroupList(query);
        // 聚合后内存分页（分组行数小，范式同 DemandManageServiceImpl.queryGroupList）
        int total = all.size();
        int pageNum = pageQuery == null || pageQuery.getPageNum() == null ? 1 : pageQuery.getPageNum();
        int pageSize = pageQuery == null || pageQuery.getPageSize() == null ? 10 : pageQuery.getPageSize();
        int fromIdx = Math.max(0, (pageNum - 1) * pageSize);
        int toIdx = Math.min(total, fromIdx + pageSize);
        List<ProductProductionGroupVo> pageRows = fromIdx >= total ? List.of() : all.subList(fromIdx, toIdx);
        TableDataInfo<ProductProductionGroupVo> rsp = new TableDataInfo<>();
        rsp.setRows(pageRows);
        rsp.setTotal(total);
        rsp.setCode(200);
        rsp.setMsg("查询成功");
        return rsp;
    }

    @Override
    public TableDataInfo<WhiteBarShipmentVo> queryWhiteBarShipmentList(WhiteBarShipmentQuery query, PageQuery pageQuery) {
        List<WhiteBarShipmentVo> all = queryWhiteBarShipmentList(query);
        // 全量查 + 内存分页（白条出库记录行数小，范式同 queryGroupPageList）
        int total = all.size();
        int pageNum = pageQuery == null || pageQuery.getPageNum() == null ? 1 : pageQuery.getPageNum();
        int pageSize = pageQuery == null || pageQuery.getPageSize() == null ? 10 : pageQuery.getPageSize();
        int fromIdx = Math.max(0, (pageNum - 1) * pageSize);
        int toIdx = Math.min(total, fromIdx + pageSize);
        List<WhiteBarShipmentVo> pageRows = fromIdx >= total ? List.of() : all.subList(fromIdx, toIdx);
        TableDataInfo<WhiteBarShipmentVo> rsp = new TableDataInfo<>();
        rsp.setRows(pageRows);
        rsp.setTotal(total);
        rsp.setCode(200);
        rsp.setMsg("查询成功");
        return rsp;
    }

    @Override
    public List<WhiteBarShipmentVo> queryWhiteBarShipmentList(WhiteBarShipmentQuery query) {
        Date beginDate = query == null ? null : query.getBeginDate();
        Date endDate = query == null ? null : query.getEndDate();
        String earNo = query == null ? null : query.getEarNo();
        Long storeId = query == null ? null : query.getStoreId();
        List<String> outMethods = query == null ? null : query.getOutMethods();
        List<String> outDests = query == null ? null : query.getOutDests();
        return baseMapper.selectWhiteBarShipmentList(beginDate, endDate, earNo, storeId, outMethods, outDests);
    }

    @Override
    public TableDataInfo<ProductProductionVo> queryPageList(ProductProductionQuery query, PageQuery pageQuery) {
        LambdaQueryWrapper<ProductProduction> wrapper = buildWrapper(query);
        Page<ProductProductionVo> page = baseMapper.selectVoPage(pageQuery.build(), wrapper);
        fillJoinNames(page.getRecords());
        return TableDataInfo.build(page);
    }

    @Override
    public List<ProductProductionVo> queryList(ProductProductionQuery query) {
        List<ProductProductionVo> list = baseMapper.selectVoList(buildWrapper(query));
        fillJoinNames(list);
        return list;
    }

    @Override
    public TableDataInfo<ProductProductionVo> queryItemPageList(ProductProductionQuery query, PageQuery pageQuery) {
        // 锁定范围二选一：① 主列表下钻 = 生产批次（生产日期 + 产品）；
        // ② 门店损耗页 / 需求下单「产品明细」= 某需求（demandId，契约 a）。
        // 两者全缺 → 返回空（避免误拉全表逐件）。
        //
        // ⚠️ row204：需求下单的「产品明细」必须走 ②。走 ① 会漏掉「今天生产、明天到店」的那批货
        // ——产出的 produce_date 是生产当天、需求的 demand_date 是到店那天，线上 97 条已挂需求的产出里
        // 有 21 条两者差一天，这些需求点开明细一行都看不到（部分到店的行几乎全是这种）。
        // demand_id 是发货清点那一刻同事务写的，与「到店量」同一把钥匙。
        boolean byBatch = query != null && query.getProductId() != null && query.getProduceDate() != null;
        boolean byDemand = query != null && query.getDemandId() != null;
        if (!byBatch && !byDemand) {
            return TableDataInfo.build(List.of());
        }
        LambdaQueryWrapper<ProductProduction> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(byBatch, ProductProduction::getProductId, query.getProductId())
            .apply(byBatch, "DATE(produce_date) = DATE({0})", query.getProduceDate())
            // 门店需求「产品明细」：排除「不履约门店直接需求」的产出 —— 礼盒组件（deliver_dest='gift'，
            // 预留礼盒打包）与后台出库（'warehouse_out'，矿山/厨房直接从仓库拿走），否则明细行数会比需求量多。
            // 两个值必须与 ShipmentServiceImpl.availableProductionWrapper 的排除项保持一致（V6 row115 的
            // clean-QA 抓到这里漏同步：那边加了 warehouse_out、这里还只排 gift）。
            // NULL-safe：白条/猪肉产出 deliver_dest 为 NULL，须保留（裸 NOT IN 会因三值逻辑把 NULL 行也排除，
            // 导致白条明细消失）。
            .and(Boolean.TRUE.equals(query.getExcludeGiftDeliver()),
                w -> w.isNull(ProductProduction::getDeliverDest)
                    .or().notIn(ProductProduction::getDeliverDest, DELIVER_DEST_GIFT, DELIVER_DEST_WAREHOUSE_OUT))
            // 门店损耗页 / 需求下单「产品明细」：按需求过滤逐件（契约 a）
            .eq(byDemand, ProductProduction::getDemandId, query.getDemandId())
            // row204：只看已发货清点的产出——与「到店量」的聚合条件逐字一致
            // （DemandArrivedQuantityFiller 也按 is_delivery_check=1 求和），
            // 两处同条件才保证「到店量 N」与明细行的抵扣量之和永远对得上。
            .eq(Boolean.TRUE.equals(query.getDeliveryChecked()), ProductProduction::getIsDeliveryCheck, 1)
            // 是否损坏过滤（契约 a；空=全部）
            .eq(query.getIsDamaged() != null, ProductProduction::getIsDamaged, query.getIsDamaged())
            // 产品序号模糊搜索（int 列 CAST 成字符串 LIKE %kw%；row115-n1）
            .apply(StringUtils.isNotBlank(query.getProductSort()),
                "CAST(product_sort AS CHAR) LIKE CONCAT('%', {0}, '%')", query.getProductSort())
            .eq(query.getStoreId() != null, ProductProduction::getStoreId, query.getStoreId())
            // admin row59：产品明细按生产时间降序（后生产的排最前）；id DESC 作同秒/并发插入的稳定 tiebreaker。
            .orderByDesc(ProductProduction::getProduceTime)
            .orderByDesc(ProductProduction::getId);
        Page<ProductProductionVo> page = baseMapper.selectVoPage(pageQuery.build(), wrapper);
        fillJoinNames(page.getRecords());
        fillProductAttributes(page.getRecords());
        return TableDataInfo.build(page);
    }

    @Override
    public ProductProductionVo queryById(Long id) {
        ProductProductionVo vo = baseMapper.selectVoById(id);
        if (vo != null) {
            fillJoinNames(List.of(vo));
        }
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markDamage(MarkDamageBo bo) {
        if (bo == null || bo.getId() == null) {
            throw new ServiceException("缺少生产记录 id");
        }
        ProductProduction production = baseMapper.selectById(bo.getId());
        if (production == null) {
            throw new ServiceException("生产记录不存在或已删除：" + bo.getId());
        }
        // KG 生产产品仅在真实发到门店且已确认到店后可标损，白条及仓库自用仍保持原规则。
        if (isKgUnit(production.getProductUnit()) && !canMarkArrivedKgDamage(production)) {
            throw new ServiceException("仅已确认到店的非白条 KG 生产产品支持记为损坏");
        }
        // 标损时间由后端取 now（前端不传，避免客户端时钟漂移）
        int affected = baseMapper.updateDamage(bo.getId(), bo.getEvidenceOssIds(), bo.getRemark(), new Date());
        if (affected == 0) {
            throw new ServiceException("生产记录不存在或已删除：" + bo.getId());
        }
        log.info("[DENGBO-DAMAGE-001] mark damage id={} evidenceOssIds={} remark={}",
            bo.getId(), bo.getEvidenceOssIds(), bo.getRemark());
    }

    private boolean canMarkArrivedKgDamage(ProductProduction production) {
        if (!Integer.valueOf(1).equals(production.getIsDeliveryCheck())
            || production.getDemandId() == null || production.getStoreId() == null
            || "mail".equals(production.getDeliverDest())
            || Integer.valueOf(2).equals(production.getDeliverType())
            || DELIVER_DEST_GIFT.equals(production.getDeliverDest())
            || DELIVER_DEST_WAREHOUSE_OUT.equals(production.getDeliverDest())) {
            return false;
        }
        DemandManage demand = demandManageMapper.selectById(production.getDemandId());
        if (demand == null || demand.getReceivedTime() == null
            || !Objects.equals(demand.getStoreId(), production.getStoreId())
            || !"store".equals(demand.getDemandType())
            || BELONG_TYPE_WHITE_BAR.equals(demand.getProductType())) {
            return false;
        }
        ProductInfo product = productInfoMapper.selectById(production.getProductId());
        return product != null && Integer.valueOf(1).equals(product.getProductAttr())
            && !BELONG_TYPE_WHITE_BAR.equals(product.getBelongType());
    }

    @Override
    public long countDamagedByDemand(Long demandId) {
        if (demandId == null) {
            return 0L;
        }
        return baseMapper.countDamagedByDemand(demandId);
    }

    @Override
    public BigDecimal sumDeliveredWeightToStore(Long storeId, Long productId, LocalDate date) {
        if (storeId == null || productId == null || date == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal weight = baseMapper.sumDeliveredWeightToStore(storeId, productId, date);
        return weight == null ? BigDecimal.ZERO : weight;
    }

    @Override
    public List<ProductInhouse> listSourceForVeg() {
        // 果蔬打包来源 = belong_type='vegetable' 且 product_attr=2(原料) 的「今天领用」活动 inhouse
        // （doc/14 §5：只显今天领用待打包）。物资领用果蔬原材料经 MatFlowServiceImpl.bridgeMaterialInhouse
        // 桥接产生（produce_date=今天）；product 维度 plot_id 可空、为冗余追溯字段。
        // G8：补 product_attr=2 守门——只把原料 inhouse 当来源，防成品（attr=1）误混入打包来源。
        // 与 listSourceForMeat（belong_type='pork'）同范式。
        List<Long> productIds = productInfoMapper.selectList(
                new LambdaQueryWrapper<ProductInfo>()
                    .select(ProductInfo::getId)
                    .eq(ProductInfo::getBelongType, BELONG_TYPE_VEGETABLE)
                    .eq(ProductInfo::getProductAttr, PRODUCT_ATTR_MATERIAL))
            .stream().map(ProductInfo::getId).toList();
        if (productIds.isEmpty()) {
            return List.of();
        }
        return productInhouseMapper.selectList(
            new LambdaQueryWrapper<ProductInhouse>()
                .in(ProductInhouse::getProductId, productIds)
                .eq(ProductInhouse::getSource, SOURCE_WAREHOUSE)
                .gt(ProductInhouse::getProductWeight, BigDecimal.ZERO)
                .apply("DATE(produce_date) = CURDATE()")
                .orderByDesc(ProductInhouse::getId)
                .last(SOURCE_PICKER_LIMIT));
    }

    @Override
    public List<ProductInhouse> listSourceForDry() {
        // 其他产品（egg/dry_good/other）打包来源 = belong_type ∈ {egg,dry_good,other} 且 product_attr=2(原料)
        // 的「今天领用」活动 inhouse（统一目标模型 G5）。镜像 listSourceForMeat/Veg：先按业态白名单 + attr=2
        // 解析 product_info id 集，再 inhouse WHERE product_id IN(...) AND DATE(produce_date)=今天 AND weight>0。
        // 修复旧实现「裸捞全表 inhouse」= 跨业态污染源（把猪肉/果蔬/白条 inhouse 也混进其他产品打包来源）。
        // 今天没领用对应原料 → 空（须先 mp 领用）。
        List<Long> productIds = productInfoMapper.selectList(
                new LambdaQueryWrapper<ProductInfo>()
                    .select(ProductInfo::getId)
                    .in(ProductInfo::getBelongType, BELONG_TYPES_OTHER_PACK)
                    .eq(ProductInfo::getProductAttr, PRODUCT_ATTR_MATERIAL))
            .stream().map(ProductInfo::getId).toList();
        if (productIds.isEmpty()) {
            return List.of();
        }
        return productInhouseMapper.selectList(
            new LambdaQueryWrapper<ProductInhouse>()
                .in(ProductInhouse::getProductId, productIds)
                .eq(ProductInhouse::getSource, SOURCE_WAREHOUSE)
                .gt(ProductInhouse::getProductWeight, BigDecimal.ZERO)
                .apply("DATE(produce_date) = CURDATE()")
                .orderByDesc(ProductInhouse::getId)
                .last(SOURCE_PICKER_LIMIT));
    }

    @Override
    public List<ProductInhouse> listSourceForMeat() {
        // 肉品打包来源 = belong_type='pork' 的「今天领用」活动 inhouse（doc/14 §5：只显今天领用待打包，
        // ear_no = 篮子标签 = 来源猪只耳号）；排除白条/蔬菜，避免混入肉品耳号去重条。今天没领用 → 空（须先 mp 领用）。
        // material_id 非空 = 经物资领用产的原料 inhouse（bridgeMaterialInhouse）；燎毛产整只白条（white_bar_id 非空、
        // material_id 空、无 prod_pick_out 流水）不是肉品打包合法领用来源（须先走白条领用/分割），排除以免「领用剩余重量」虚高于今日出库。
        List<Long> productIds = productInfoMapper.selectList(
                new LambdaQueryWrapper<ProductInfo>()
                    .select(ProductInfo::getId)
                    .eq(ProductInfo::getBelongType, BELONG_TYPE_PORK))
            .stream().map(ProductInfo::getId).toList();
        if (productIds.isEmpty()) {
            return List.of();
        }
        return productInhouseMapper.selectList(
            new LambdaQueryWrapper<ProductInhouse>()
                .in(ProductInhouse::getProductId, productIds)
                .eq(ProductInhouse::getSource, SOURCE_WAREHOUSE)
                .isNotNull(ProductInhouse::getMaterialId)
                .gt(ProductInhouse::getProductWeight, BigDecimal.ZERO)
                .apply("DATE(produce_date) = CURDATE()")
                .orderByDesc(ProductInhouse::getId)
                .last(SOURCE_PICKER_LIMIT));
    }

    @Override
    public List<ProductInhouse> listSourceForCelery() {
        // 同 listSourceForVeg：belong_type='vegetable' + attr=2 原料维度（G8 同守门，防成品混入）+「今天领用」过滤（doc/14 §5）。
        // 重口味/保鲜库差异在库位，不在 belong_type。
        List<Long> productIds = productInfoMapper.selectList(
                new LambdaQueryWrapper<ProductInfo>()
                    .select(ProductInfo::getId)
                    .eq(ProductInfo::getBelongType, BELONG_TYPE_VEGETABLE)
                    .eq(ProductInfo::getProductAttr, PRODUCT_ATTR_MATERIAL))
            .stream().map(ProductInfo::getId).toList();
        if (productIds.isEmpty()) {
            return List.of();
        }
        return productInhouseMapper.selectList(
            new LambdaQueryWrapper<ProductInhouse>()
                .in(ProductInhouse::getProductId, productIds)
                .eq(ProductInhouse::getSource, SOURCE_WAREHOUSE)
                .gt(ProductInhouse::getProductWeight, BigDecimal.ZERO)
                .apply("DATE(produce_date) = CURDATE()")
                .orderByDesc(ProductInhouse::getId)
                .last(SOURCE_PICKER_LIMIT));
    }

    @Override
    public List<Map<String, Object>> listWhiteBarShipStores(Long productId) {
        if (productId == null) { return List.of(); }
        ProductInfo product = productInfoMapper.selectById(productId);
        if (product == null || !BELONG_TYPE_WHITE_BAR.equals(product.getBelongType())
            || !Integer.valueOf(0).equals(product.getProductStatus())) { return List.of(); }
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (StoreDemandCopiesVo demand : listWhiteBarStoreDemandCopies(productId)) {
            if (demand.getCopies() == null || demand.getCopies().compareTo(BigDecimal.ONE) < 0) { continue; }
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("storeId", String.valueOf(demand.getStoreId()));
            item.put("storeName", demand.getStoreName());
            item.put("demandQty", demand.getCopies());
            result.add(item);
        }
        return result;
    }

    @Override
    public List<ProductInhouse> listSourceForWhiteBar() {
        // 来源 = belong_type ∈ {white_bar, pork} 的活动 inhouse
        // （白条整只=燎毛产 cutPart 空+whiteBarId 非空；猪肉部位=分割产 cutPart 非空）。
        List<Long> productIds = productInfoMapper.selectList(
                new LambdaQueryWrapper<ProductInfo>()
                    .select(ProductInfo::getId)
                    .in(ProductInfo::getBelongType, List.of(BELONG_TYPE_WHITE_BAR, BELONG_TYPE_PORK)))
            .stream().map(ProductInfo::getId).toList();
        if (productIds.isEmpty()) {
            return List.of();
        }
        return productInhouseMapper.selectList(
            new LambdaQueryWrapper<ProductInhouse>()
                .in(ProductInhouse::getProductId, productIds)
                .eq(ProductInhouse::getSource, SOURCE_WAREHOUSE)
                .gt(ProductInhouse::getProductWeight, BigDecimal.ZERO)
                // P3-21：白条排酸后可跨天出库，故不限今天（区别于果蔬/肉品当天处理——其余 4 个 picker 带
                // DATE(produce_date)=CURDATE()）。此处刻意省略今日过滤，非漏写。
                .orderByDesc(ProductInhouse::getId)
                .last("LIMIT 50"));
    }

    @Override
    public List<StoreDemandCopiesVo> listStoreDemandCopies(Long productId) {
        if (productId == null) {
            return List.of();
        }
        // 打包台只显示「当天」已确认门店需求（与发货月台 demand_date=today 一致，Kevin 2026-06-26）。
        return demandManageMapper.selectStoreDemandCopies(productId, LocalDate.now(PACK_TODAY_ZONE));
    }

    @Override
    public List<StoreDemandCopiesVo> listWhiteBarStoreDemandCopies(Long productId) {
        if (productId == null) { return List.of(); }
        return demandManageMapper.selectWhiteBarStoreDemandCopies(productId);
    }

    @Override
    public Map<String, List<StoreDemandCopiesVo>> listStoreDemandCopiesBatch(List<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Map.of();
        }
        List<org.dromara.djs.warehouse.pack.domain.vo.StoreDemandCopiesRowVo> rows =
            demandManageMapper.selectStoreDemandCopiesBatch(productIds, LocalDate.now(PACK_TODAY_ZONE));
        Map<String, List<StoreDemandCopiesVo>> out = new HashMap<>();
        for (org.dromara.djs.warehouse.pack.domain.vo.StoreDemandCopiesRowVo r : rows) {
            StoreDemandCopiesVo vo = new StoreDemandCopiesVo();
            vo.setStoreId(r.getStoreId());
            vo.setStoreName(r.getStoreName());
            vo.setCopies(r.getCopies());
            out.computeIfAbsent(String.valueOf(r.getProductId()), k -> new java.util.ArrayList<>()).add(vo);
        }
        return out;
    }

    @Override
    public VegDailyLossVo queryVegDailyLoss(Date statDate) {
        // statDate 为空 → 当天；mapper 用 COALESCE(DATE(#{flowDate}), CURDATE()) 兜底，这里仅算回显日期
        LocalDate day = statDate == null
            ? LocalDate.now()
            : statDate.toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDate();

        // 领用 = pick_out（物资领用出库，MatFlowServiceImpl.pick 写）
        BigDecimal picked = nullSafeStock(
            stockFlowMapper.sumVegFlowByTypeAndDate(FLOW_TYPE_PICK_OUT, statDate));
        // 打包 = pack_in（果蔬打包 submitVegPack 写入库流水，不写 pack_consume）
        BigDecimal packed = nullSafeStock(
            stockFlowMapper.sumVegFlowByTypeAndDate(FLOW_TYPE_PACK_IN, statDate));
        // 退回 = return_in（物资领用退回）
        BigDecimal returned = nullSafeStock(
            stockFlowMapper.sumVegFlowByTypeAndDate(FLOW_TYPE_RETURN_IN, statDate));
        // 饲喂：物资领用 V1 无果蔬饲喂操作，该项恒 0（毛菜处理间饲喂是步9 另一阶段，不在步14 重复扣）；
        // 待客户确认是否需新增物资领用饲喂来源（findings 步14）。
        BigDecimal feed = BigDecimal.ZERO;

        // 日损耗 = 领用 − 打包 − 退回 − 饲喂；负值（录入未配齐）归零
        BigDecimal loss = picked.subtract(packed).subtract(returned).subtract(feed);
        if (loss.signum() < 0) {
            loss = BigDecimal.ZERO;
        }

        VegDailyLossVo vo = new VegDailyLossVo();
        vo.setStatDate(day.toString());
        vo.setPickedWeight(picked);
        vo.setPackedWeight(packed);
        vo.setReturnedWeight(returned);
        vo.setFeedWeight(feed);
        vo.setLossWeight(loss);
        return vo;
    }

    // ============================================================
    // helpers
    // ============================================================

    /**
     * 生成追溯码并回填 {@code ProductProduction.traceCode}（同事务 UPDATE）+ 写 in_stock 事件流水（TRC-CORE-001）。
     *
     * <p>4 个打包入口（veg/gift/dry/celery）INSERT {@code product_production} 后统一调用。追溯写在主事务内，
     * 但 {@link ITraceService#recordEvent} 内部自带 try-catch 容错（追溯写失败不抛、不拖垮打包）。
     * protected 方便单测 stub。</p>
     *
     * @param p      已 INSERT 的生产记录（含 id / productId）
     * @param earNo  来源耳号（猪肉链；果蔬 / 礼盒传 null）
     * @param plotId 来源地块（果蔬链；猪肉 / 礼盒传 null）
     */
    protected void fillTraceCode(ProductProduction p, String earNo, Long plotId) {
        // 追溯码仅猪肉链（pork/white_bar）+ 果蔬（vegetable）生成；礼盒 / 干货 / 鸡蛋 / 其他产品不需要追溯码
        // （Kevin 2026-06-26）。非追溯业态直接 return：不生码、不回填 trace_code、不写 in_stock 追溯事件。
        ProductInfo product = productInfoMapper.selectById(p.getProductId());
        String belongType = product == null ? null : product.getBelongType();
        if (!BELONG_TYPE_PORK.equals(belongType)
            && !BELONG_TYPE_WHITE_BAR.equals(belongType)
            && !BELONG_TYPE_VEGETABLE.equals(belongType)) {
            return;
        }
        // 追溯码归属门店 = 该生产记录 store_id（需求 C：打印追溯码记门店）
        String produceCode = traceService.genCode(p.getProductId(), earNo, plotId, p.getStoreId());
        p.setTraceCode(produceCode);
        baseMapper.updateById(p);
        // 追溯时间轴每节点重量：入库节点重量 = 该生产记录 productWeight
        traceService.recordEvent(produceCode, TraceContentConst.IN_STOCK, p.getProductWeight());
    }

    /**
     * 校验来源 inhouse 存在 + 未被消耗（V1 软删模型：del_flag='1' 视为已消耗）+ 跨域隔离。
     *
     * <p>P1-2：仓库打包/出库只认仓库分割产（{@code source='warehouse'}），拒绝门店现场分割
     * （{@code source='store'}，STR-SPLIT-001）；防前端绕过 picker 直接传 store 行 id 跨域取库存。</p>
     */
    private ProductInhouse requireLockedWhiteBarOutSource(Long inhouseId) {
        ProductInhouse source = requireActiveInhouse(inhouseId);
        if (source.getWhiteBarId() == null) { return source; }
        if (barInfoMapper.selectForUpdate(source.getWhiteBarId()) == null) {
            throw new ServiceException("来源白条不存在或已删除");
        }
        ProductInhouse current = productInhouseMapper.selectOne(new LambdaQueryWrapper<ProductInhouse>()
            .eq(ProductInhouse::getId, inhouseId).last("FOR UPDATE"));
        if (current == null || !SOURCE_WAREHOUSE.equals(current.getSource())
            || !java.util.Objects.equals(source.getWhiteBarId(), current.getWhiteBarId())) {
            throw new ServiceException("来源过程产品已消耗或变更，请刷新后重试");
        }
        return current;
    }

    protected ProductInhouse requireActiveInhouse(Long inhouseId) {
        ProductInhouse src = productInhouseMapper.selectById(inhouseId);
        if (src == null) {
            throw new ServiceException("来源过程产品不存在或已消耗：" + inhouseId);
        }
        if (!SOURCE_WAREHOUSE.equals(src.getSource())) {
            throw new ServiceException("来源不是仓库分割产，不可在仓库打包/出库（来源=" + src.getSource() + "）：" + inhouseId);
        }
        return src;
    }

    /** 黄萝卜独立原料需要按对应成品打包，确保库存扣减、追溯和退回使用同一种原料。 */
    private void validateYellowCarrotMaterial(ProductInfo target, ProductInhouse source) {
        Long sourceMaterial = source.getProductId();
        Long targetMaterial = target.getProductMaterial();
        if (Objects.equals(sourceMaterial, targetMaterial)) {
            return;
        }
        List<Long> materialIds = Stream.of(sourceMaterial, targetMaterial).filter(Objects::nonNull).toList();
        if (productInfoMapper.selectBatchIds(materialIds).stream()
            .anyMatch(material -> YELLOW_CARROT_MATERIAL_CODE.equals(material.getProductId()))) {
            throw new ServiceException("黄色胡萝卜原料与所选成品不匹配，请重新选择原料和成品");
        }
    }

    /**
     * 校验产品存在 + 是发货品。
     */
    protected ProductInfo requireDeliveryProduct(Long productId) {
        ProductInfo product = productInfoMapper.selectById(productId);
        if (product == null) {
            throw new ServiceException("产品不存在：" + productId);
        }
        if (product.getIsDelivery() == null || product.getIsDelivery() != 1) {
            throw new ServiceException("产品不是发货品（is_delivery != 1）：" + productId);
        }
        return product;
    }

    /**
     * 校验库位存在。
     */
    protected void requireLocation(Long locationId) {
        LocationInfo location = locationInfoMapper.selectById(locationId);
        if (location == null) {
            throw new ServiceException("入库库位不存在：" + locationId);
        }
    }

    /**
     * 解析入库库位（FIX-WMS-PACK-CASHIER 决策 2）：前端打包收银台不再采集入库库位。
     *
     * <p>优先级：① 入参 {@code boLocationId} 非空 → 校验存在后用；
     * ② 否则取该产品配置的入库库位（{@code product_info.store_location_id} 逗号分隔列表首个有效项）；
     * ③ 仍无 → 取首个可用库位（{@code t_warehouse_location_info} 未软删按 id 升序第一条）兜底。
     * 全部落空（系统未建任何库位）→ 抛 ServiceException。</p>
     *
     * @param boLocationId 前端传入的库位 id（可空）
     * @param product      目标打包产品（取其 store_location_id 配置）
     * @return 解析出的有效库位 id（非空）
     */
    protected Long resolveLocationId(Long boLocationId, ProductInfo product) {
        // ① 前端显式传了库位 → 校验存在后用
        if (boLocationId != null) {
            requireLocation(boLocationId);
            return boLocationId;
        }
        // ② 产品配置的入库库位（store_location_id 逗号分隔，取首个存在的有效项）
        if (product != null && StringUtils.isNotBlank(product.getStoreLocationId())) {
            for (String token : product.getStoreLocationId().split(",")) {
                String trimmed = token.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                Long candidate;
                try {
                    candidate = Long.valueOf(trimmed);
                } catch (NumberFormatException ex) {
                    continue;
                }
                if (locationInfoMapper.selectById(candidate) != null) {
                    return candidate;
                }
            }
        }
        // ③ 首个可用库位兜底
        LocationInfo first = locationInfoMapper.selectList(
                new LambdaQueryWrapper<LocationInfo>()
                    .orderByAsc(LocationInfo::getId)
                    .last("LIMIT 1"))
            .stream().findFirst().orElse(null);
        if (first == null) {
            throw new ServiceException("系统未配置任何入库库位，无法打包入库（请先在仓库管理 → 库位维护新建库位）");
        }
        return first.getId();
    }

    /**
     * 打包前置 fail-fast：选中来源 inhouse 余量 ≥ 本次打包实重，否则抛（在任何写操作前拦截，
     * 避免超扣产生 orphan production；与 {@link #consumeInhouse} 的行锁原子扣减互为内外两道闸）。
     */
    private void requireInhouseEnough(ProductInhouse src, BigDecimal packWeight) {
        BigDecimal remain = src.getProductWeight() == null ? BigDecimal.ZERO : src.getProductWeight();
        if (packWeight != null && remain.compareTo(packWeight) < 0) {
            throw new ServiceException("来源待打包库存不足：当前 " + remain.stripTrailingZeros().toPlainString()
                + "，本次打包 " + packWeight.stripTrailingZeros().toPlainString());
        }
    }

    /**
     * 消耗来源 inhouse：按本次打包实重 {@code consumeWeight} 从该行待打包重量中部分扣减。
     *
     * <p>支持「一行领用 WIP 分多次打包」，让打包卡「原材料库存 = Σ 活动 inhouse」随打包逐份递减
     * （doc/14 §1 不变式 5）。规则：</p>
     * <ul>
     *   <li>{@code consumeWeight} 缺失/≤0 → 兜底整行软删（旧全量语义）</li>
     *   <li>打包量 &gt; 来源余量 → 抛 {@link ServiceException} 拒绝（防超扣；事务回滚）</li>
     *   <li>正好用尽 → 先 {@link ProductInhouseMapper#deductWeightById} 扣到 0 拿行锁，再整行软删</li>
     *   <li>未用尽 → {@link ProductInhouseMapper#deductWeightById} 行锁原子扣减（affected=0=并发抢占→回滚）</li>
     * </ul>
     *
     * <p>row60：「正好用尽」这一支<b>不能</b>直接 {@code deleteById} —— {@code deleteById} 不带
     * {@code product_weight >= qty} 条件也不看影响行数，两个工人同时打同一来源时双方都会"删成功"，
     * 各自按自己读到的快照产出成品 = 凭空多产。改为先走带条件的 {@code deductWeightById} 扣到 0
     * （affected=0 即已被别人抢走 → 抛 → 事务回滚），拿到这道闸再软删。
     * {@link #consumePoolFifo} 跨行扣时中间每一行<b>必然</b>命中这一支，所以这条路径从「罕见」变成了「常走」。</p>
     */
    protected void consumeInhouse(ProductInhouse src, BigDecimal consumeWeight) {
        BigDecimal current = src.getProductWeight() == null ? BigDecimal.ZERO : src.getProductWeight();
        if (consumeWeight == null || consumeWeight.signum() <= 0) {
            productInhouseMapper.deleteById(src.getId());
            return;
        }
        if (current.compareTo(consumeWeight) < 0) {
            throw new ServiceException("来源待打包库存不足：当前 " + current.stripTrailingZeros().toPlainString()
                + "，本次打包 " + consumeWeight.stripTrailingZeros().toPlainString());
        }
        if (!tryConsumeInhouse(src, consumeWeight)) {
            throw new ServiceException("来源待打包库存不足或已被占用，请刷新后重试");
        }
    }

    /**
     * 单行原子扣减：带条件的 {@link ProductInhouseMapper#deductWeightById}（{@code product_weight >= qty}）
     * 拿行锁，用尽则再软删。
     *
     * @return {@code false} = 这一行已被别的事务抢走（affected=0），调用方自行决定是抛还是顺延下一行
     */
    private boolean tryConsumeInhouse(ProductInhouse src, BigDecimal consumeWeight) {
        if (productInhouseMapper.deductWeightById(src.getId(), consumeWeight) == 0) {
            return false;
        }
        BigDecimal current = src.getProductWeight() == null ? BigDecimal.ZERO : src.getProductWeight();
        if (current.compareTo(consumeWeight) == 0) {
            productInhouseMapper.deleteById(src.getId());
        }
        return true;
    }

    /**
     * row60：解析来源池 —— <b>按「来源行自己所属原材料的业态」分岔，不是按目标成品的业态</b>。
     *
     * <p>池必须与「产出这条 src 的那个 picker」是同一个集合，而 4 个 picker 正是按<b>来源原材料</b>的
     * {@code belong_type} 分的（{@link #listSourceForMeat} / {@link #listSourceForVeg} /
     * {@link #listSourceForCelery} / {@link #listSourceForDry}）。若改按目标成品的 belong_type 选池，
     * 目标与来源可以不同族（打包接口不校验二者关系，手搓请求即可），猪肉/白条来源就会落进
     * {@link #resolveMaterialSourcePool}（只按 product_id、无 ear_no、无 material_id 非空）——
     * 跨耳号吃别的猪、并吃掉未领用的燎毛整只白条。</p>
     *
     * <p>不认识的来源业态（白条整只 white_bar、包材/饲料/种子等）本就不是这 3 个打包口的合法来源，
     * <b>不放宽</b>：退回「只认这一条行」的单行语义（与 row60 之前的行为一致），把口子留死。</p>
     */
    private List<ProductInhouse> resolveSourcePool(ProductInhouse src) {
        ProductInfo srcProduct = src.getProductId() == null ? null : productInfoMapper.selectById(src.getProductId());
        String family = srcProduct == null ? null : srcProduct.getBelongType();
        if (BELONG_TYPE_PORK.equals(family)) {
            return resolveMeatSourcePool(src);
        }
        if (BELONG_TYPE_VEGETABLE.equals(family)) {
            return resolvePlotSourcePool(src);
        }
        // family 可能为 null（来源产品已删/查不到）—— List.of(...) 是 immutable list，contains(null) 会抛 NPE
        if (family != null && BELONG_TYPES_OTHER_PACK.contains(family)) {
            return resolveMaterialSourcePool(src);
        }
        return List.of(src);
    }

    /**
     * row32：肉品打包来源池 = 同 (product_id, ear_no) 的今日仓库分割产 inhouse（与 {@link #listSourceForMeat}
     * 同过滤：source=warehouse、material_id 非空、product_weight&gt;0、DATE(produce_date)=CURDATE()），FIFO 排序
     * （produce_date、id 升序）。分多次领用同耳号 = 多条行；库存判定/扣减按池总重而非单条。空 → 兜底含 src 自身。
     *
     * <p>row60：{@code ear_no} 为空时用 {@code ear_no IS NULL} 而非恒假的 {@code ear_no = NULL} —— 对应前端
     * 「无耳号」哨兵（{@code NO_EAR_SENTINEL}，外购/无耳标猪肉聚合成单个可选项，见 SkuPackForm 的
     * earToggleOptions / onEarChange），其 {@code wipStockMap} per-ear 展示也正是按「同原材料 + 无耳号」求和。
     * <b>{@code material_id 非空} 这一条必须保留</b>：燎毛产整只白条（white_bar_id 非空、material_id 空）
     * 不是肉品打包的合法领用来源（须先走白条领用/分割），漏掉它打包会静默吃掉未领用的白条。</p>
     */
    private List<ProductInhouse> resolveMeatSourcePool(ProductInhouse src) {
        LambdaQueryWrapper<ProductInhouse> w = new LambdaQueryWrapper<ProductInhouse>()
            .eq(ProductInhouse::getProductId, src.getProductId())
            .eq(ProductInhouse::getSource, SOURCE_WAREHOUSE)
            .isNotNull(ProductInhouse::getMaterialId)
            .gt(ProductInhouse::getProductWeight, BigDecimal.ZERO)
            .apply("DATE(produce_date) = CURDATE()")
            .orderByAsc(ProductInhouse::getProduceDate)
            .orderByAsc(ProductInhouse::getId);
        if (src.getEarNo() == null) {
            w.isNull(ProductInhouse::getEarNo);
        } else {
            w.eq(ProductInhouse::getEarNo, src.getEarNo());
        }
        List<ProductInhouse> pool = productInhouseMapper.selectList(w);
        return pool.isEmpty() ? List.of(src) : pool;
    }

    /**
     * row60：果蔬/芹菜打包来源池 = 同「原材料(product_id) + 地块(plot_id)」的今日领用活动 inhouse，
     * <b>不含库位维度</b>。
     *
     * <p>同一原材料同一地块可产生多行 inhouse：① 从不同库位分多次领用（每次领用只扣一个库位的篮，
     * 见 {@code MatFlowServiceImpl.consumeVegBaskets}）；② 同库位内该地块有多个篮子。
     * 甲方口径（V6 row60）：「不同库位的出来的库存可以一起进行生产扣除」——这些行合成一个池整体判定 + FIFO 跨行扣。</p>
     *
     * <p>过滤条件与 {@link #listSourceForVeg} / {@link #listSourceForCelery} 逐条相同
     * （source=warehouse、product_weight&gt;0、DATE(produce_date)=CURDATE()），保证打包卡「领用剩余重量」
     * （前端按 原材料+地块 跨行求和）与扣减口径同源 —— 修的正是「屏幕显示 2117g、提交只认单行 117g」。</p>
     *
     * <p>{@code plot_id} 为空（外购无地块来源）→ 池 = 同原材料的全部无地块行，与前端「无地块信息」哨兵同义
     * （不能写成 {@code eq(plotId, null)}：MyBatis-Plus 会生成恒假的 {@code plot_id = NULL}）。
     * FIFO（produce_date、id 升序）。空 → 兜底含 src 自身。</p>
     */
    private List<ProductInhouse> resolvePlotSourcePool(ProductInhouse src) {
        LambdaQueryWrapper<ProductInhouse> w = new LambdaQueryWrapper<ProductInhouse>()
            .eq(ProductInhouse::getProductId, src.getProductId())
            .eq(ProductInhouse::getSource, SOURCE_WAREHOUSE)
            .gt(ProductInhouse::getProductWeight, BigDecimal.ZERO)
            .apply("DATE(produce_date) = CURDATE()")
            .orderByAsc(ProductInhouse::getProduceDate)
            .orderByAsc(ProductInhouse::getId);
        if (src.getPlotId() == null) {
            w.isNull(ProductInhouse::getPlotId);
        } else {
            w.eq(ProductInhouse::getPlotId, src.getPlotId());
        }
        List<ProductInhouse> pool = productInhouseMapper.selectList(w);
        return pool.isEmpty() ? List.of(src) : pool;
    }

    /**
     * row60：其他产品（egg / dry_good / other）打包来源池 = 同原材料(product_id) 的今日领用活动 inhouse 全部行。
     *
     * <p>这些业态的领用既不带地块也不带耳号标签，「其他产品打包管理」页也没有地块/耳号选择器
     * （{@code auto-source}，前端按目标成品的有效原材料自动解析来源）—— 工人无从指定「扣哪个地块」，
     * 故池就按原材料一档到底，与前端「领用剩余重量」（{@code wipStockMap} 按原材料跨行求和）严格同口径。</p>
     *
     * <p><b>明确取舍</b>：这里刻意<b>不</b>加 plot 谓词。若加上，池会窄于卡片显示的数（该原材料若同时存在
     * 带地块和不带地块的领用行），就把 row60 这个「显示能打、提交说不够」的 bug 换个业态重演一遍。
     * 放弃的是「其他产品也按地块分池」——代价是该业态的地块标签不参与扣减，可接受：其页面本就没有地块维度。</p>
     *
     * <p>⚠️ <b>只给 egg/dry_good/other 用，不能给猪肉用</b>：{@code submitDryPack} 同时服务肉品打包页，
     * 而肉品页有「无耳号」哨兵可选（外购/无耳标猪肉）。猪肉一律走 {@link #resolveMeatSourcePool}
     * （它带 {@code ear_no} 匹配 + {@code material_id 非空}），否则无耳号打包会跨耳号吃别的猪、
     * 还会吃掉未领用的燎毛白条。</p>
     *
     * <p>过滤条件与 {@link #listSourceForDry} 逐条相同。FIFO（produce_date、id 升序）。空 → 兜底含 src 自身。</p>
     */
    private List<ProductInhouse> resolveMaterialSourcePool(ProductInhouse src) {
        LambdaQueryWrapper<ProductInhouse> w = new LambdaQueryWrapper<ProductInhouse>()
            .eq(ProductInhouse::getProductId, src.getProductId())
            .eq(ProductInhouse::getSource, SOURCE_WAREHOUSE)
            .gt(ProductInhouse::getProductWeight, BigDecimal.ZERO)
            .apply("DATE(produce_date) = CURDATE()")
            .orderByAsc(ProductInhouse::getProduceDate)
            .orderByAsc(ProductInhouse::getId);
        List<ProductInhouse> pool = productInhouseMapper.selectList(w);
        return pool.isEmpty() ? List.of(src) : pool;
    }

    /** row32：来源池总余量 ≥ 本次打包实重，否则抛（口径：同耳号原材料领用总重，而非单行最大）。 */
    private void requirePoolEnough(List<ProductInhouse> pool, BigDecimal packWeight) {
        if (packWeight == null) {
            return;
        }
        BigDecimal total = pool.stream()
            .map(x -> x.getProductWeight() == null ? BigDecimal.ZERO : x.getProductWeight())
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(packWeight) < 0) {
            throw new ServiceException("来源待打包库存不足：当前 " + total.stripTrailingZeros().toPlainString()
                + "，本次打包 " + packWeight.stripTrailingZeros().toPlainString());
        }
    }

    /**
     * row32：按 FIFO 从来源池逐行扣减本次打包实重（{@link #tryConsumeInhouse} 单行部分扣/整行软删 + 行锁）。
     *
     * <p>row60：某一行被别的事务抢走（{@code affected=0}）时<b>顺延到池里下一行</b>，不整笔抛。
     * 合池之后所有人都从 FIFO 首行开始扣，若抢不到就抛，两个工人各自选了不同的行也会互相打架 ——
     * 池里明明还有货却报「打包失败」，工人看到的正是 row60 那句话。顺延后只有「整池真的凑不够」
     * 才由末尾那道闸抛（此时它是可达的、也有用例覆盖）。</p>
     *
     * <p>被抢的那行即使还剩一点零头也整行跳过（不重读再算），换取实现简单；代价是极小概率下少用一点余量，
     * 不会超扣、不会产生 orphan 产出。</p>
     */
    private void consumePoolFifo(List<ProductInhouse> pool, BigDecimal packWeight) {
        if (packWeight == null || packWeight.signum() <= 0) {
            if (!pool.isEmpty()) {
                productInhouseMapper.deleteById(pool.get(0).getId());
            }
            return;
        }
        BigDecimal remain = packWeight;
        for (ProductInhouse row : pool) {
            if (remain.signum() <= 0) {
                break;
            }
            BigDecimal avail = row.getProductWeight() == null ? BigDecimal.ZERO : row.getProductWeight();
            if (avail.signum() <= 0) {
                continue;
            }
            BigDecimal take = avail.min(remain);
            if (!tryConsumeInhouse(row, take)) {
                continue;
            }
            remain = remain.subtract(take);
        }
        if (remain.signum() > 0) {
            throw new ServiceException("来源待打包库存不足或已被占用，请刷新后重试");
        }
    }

    /**
     * 回填打包产出记录的原材料溯源列（row161/162 修复：material_id/material_consume 打包时从未落库）。
     *
     * <p>读侧 mapper（{@link #fillJoinNames} 按 material_id 关联原料名/单位）与前端列早已就绪，
     * 但写侧此前从 {@code bo.getMaterialId()/getMaterialConsume()} 取值 —— 前端打包提交体从不传这两字段 →
     * 全表恒 NULL。改由后端自动算：</p>
     * <ul>
     *   <li>{@code material_id} = 来源 {@code product_inhouse} 的 {@code product_id}
     *       （= 物资领用 {@code bridgeMaterialInhouse} 时那个进 inhouse 的原料 productId，与 consumeInhouse 扣减的同一行）。</li>
     *   <li>{@code material_consume} = 本次从该来源实际消耗的重量 kg（= 打包重量，与 {@link #consumeInhouse}
     *       的扣减量同口径）。</li>
     * </ul>
     *
     * <p>仅果蔬/干货/芹菜等「领用原料 → 打包成品」路径调用（源 inhouse ≠ 成品）。礼盒打包无来源原料
     * （独立成品、不消耗任何 inhouse），故不调用、两列保持 NULL 为正确语义。</p>
     */
    private void fillMaterialTrace(ProductProduction p, ProductInhouse src, BigDecimal consumeWeight) {
        if (src != null) {
            p.setMaterialId(src.getProductId());
        }
        p.setMaterialConsume(consumeWeight);
    }

    /**
     * UPSERT location_stock += qty（打包入库）：先 UPDATE 增量，affected=0（该 product+location
     * 无既有行）→ INSERT 新行。复刻 WarehousePurchaseInServiceImpl 的 upsert 范式，修复"打包入库
     * 静默不建库存行 → 礼盒组件扣减找不到行报『组件库存不足』"（WMS-PACK-UPSERT-001）。
     */
    protected void upsertLocationStock(Long locationId, ProductProduction p, BigDecimal qty, Long userId) {
        int updated = locationStockMapper.addByProductLocation(locationId, p.getProductId(), qty, userId);
        if (updated == 0) {
            LocationStock fresh = new LocationStock();
            fresh.setLocationId(locationId);
            fresh.setProductId(p.getProductId());
            fresh.setProductName(p.getProductName());
            fresh.setProductUnit(p.getProductUnit());
            fresh.setProductStock(qty);
            fresh.setIsEnd(0);
            fresh.setOperatorId(userId);
            locationStockMapper.insert(fresh);
        }
    }

    /**
     * 打包即扣需求（需求 C）：替代原「发货确认扣 shipped_count」，避免双扣。
     *
     * <p>每个打包业态产出 {@code product_production} 后调用：按 {@code productId + storeId} 查该门店
     * <b>全部未完成需求行</b>（{@link DemandManageMapper#selectUncompletedDemands}，需求日升序），按序
     * 逐行对 {@code shipped_count} 原子累加（{@link DemandManageMapper#incrementShipped}）直到本次打包量
     * {@code packQty} 用尽。<b>必须跨行扣</b>——同门店同产品同一天会有多行需求（门店分批下单），而打包台
     * 屏上的「剩余需求」是跨行求和，只扣最早一行会让工人照屏幕打的量对不上、剩下的行永远备不齐。
     * 「门店需求剩余 = demand_quantity − shipped_count」，读取端已有 {@code GREATEST(...,0)} 防负兜底。</p>
     *
     * <p>{@code storeId} 为空（如礼盒未绑门店）或查不到匹配未完成需求 → log.warn 跳过，<b>不报错</b>
     * （打包本身已成功，需求扣减是附带的反向更新，不阻塞主链路）。</p>
     *
     * <p>注意：此处只累加 {@code shipped_count}，<b>不</b>推进需求状态机（避免脱离 sa-token 上下文的
     * operator 问题）；状态机推进仍由发货确认链路 {@code ShipmentConfirmedEventListener} 在到量时处理。</p>
     *
     * @param productId 打包目标产品 id
     * @param storeId   门店 id（可空）
     * @param packQty   本次打包产出量（与 demand_quantity 同单位）
     */
    /**
     * 组件打包（果蔬/猪肉/其他）的门店需求履约：按发送位置分流。
     *
     * <ul>
     *   <li>发送位置=礼盒（{@code deliver_dest='gift'}）：该成品是<b>礼盒组件</b>，预留给礼盒打包消耗、
     *       不进发货月台（{@code findAvailableProductionsForDemand} 已排除），故<b>不强制选门店、不扣门店直接需求</b>
     *       （门店需求由礼盒打包按盒数扣减；若此处也扣，门店同时下「散装某品 + 礼盒」时该品会被超扣）。</li>
     *   <li>其余（发货月台 {@code platform}/默认）：直接履约门店需求，<b>须选门店</b>（需求 C），
     *       打包即扣门店最早未完成需求（发货确认不再扣，防双扣）。</li>
     * </ul>
     */
    /**
     * 本次打包应扣的「门店需求量」，恒为 1 份。
     *
     * <p>Kevin 2026-07-14 复申：所有打包提交 1 次 = 恰好扣 1 份（整数），与录入重量 / {@code material_num} 无关，
     * 不可能出现小数。故不论产品是否配计量规则、录入的是重量还是份数，一次打包成功都只扣 1 份门店需求。</p>
     *
     * <p>礼盒打包不走此口（{@code submitGiftPack} 直接按盒数 packBoxCount 扣）。</p>
     */
    protected BigDecimal resolveDemandDeductQty(ProductInfo product, BigDecimal packWeightKg) {
        return BigDecimal.ONE;
    }

    /**
     * 「其他产品打包」（非 KG 成品）本次应扣的门店需求量 —— 甲方 2026-08-06（V6 row34）改口径。
     *
     * <p>原口径是恒扣 1 份（Kevin 2026-07-14），现场表现为「原需求 4 枚，打包量输入 4，需求只减了 1 枚」。
     * 甲方明确：「如果生产产品单位是非KG时，显示的是打包量，打包量是输入了多少减去对应的量」。</p>
     *
     * <p>取值规则：</p>
     * <ul>
     *   <li>{@code packQuantity} 有值且 &gt; 0 → 按它扣（前端只在录入框显示「打包量」时才回传，
     *       即原材料按件计量的其他产品打包；份数模式下它是<b>份数</b>而非原材料消耗量）。</li>
     *   <li>{@code packQuantity} 为空 / ≤ 0 → 回落 1 份。覆盖三类：重量模式（录入框显示的是产品重量，
     *       录入 500 是 500 克不是 500 份，按它扣会把需求瞬间清零）、肉品打包页、以及尚未升级的老客户端。</li>
     * </ul>
     *
     * <p>扣减上界仍由 {@link #deductDemandOnPack} 的「不得超过该需求剩余份数」+ {@code incrementShipped}
     * 的 DB 端原子守卫兜住，本方法只决定量、不负责封顶。</p>
     *
     * @param product      目标成品（非 KG 单位）
     * @param packQuantity 前端回传的打包量（成品单位），可空
     * @return 应扣需求量（≥ 1 份或前端回传的打包量）
     */
    protected BigDecimal resolveDryDemandDeductQty(ProductInfo product, BigDecimal packQuantity) {
        if (packQuantity != null && packQuantity.signum() > 0) {
            return packQuantity;
        }
        return resolveDemandDeductQty(product, null);
    }

    protected void fulfillDirectDemandOnPack(Long productId, Long storeId, BigDecimal packQty, String deliverDest) {
        if (DELIVER_DEST_GIFT.equals(deliverDest)) {
            // 礼盒组件：不绑门店、不扣直接需求（履约在礼盒打包环节）
            return;
        }
        if (storeId == null) {
            throw new ServiceException("请选择门店");
        }
        deductDemandOnPack(productId, storeId, packQty);
    }

    protected void deductDemandOnPack(Long productId, Long storeId, BigDecimal packQty) {
        if (storeId == null || productId == null || packQty == null || packQty.signum() <= 0) {
            return;
        }
        // 打包台屏幕上那个「剩余需求」是**跨行求和**（selectStoreDemandCopies 按门店 SUM，可能同日多行、
        // 也可能今天 + 明天各一行）。扣减若只吃最早那一行，工人照着屏幕上的 17 份打就会被
        // 「剩余 9，本次 17」拒掉 —— 屏幕说 17、系统只让打 9，无从解释。
        // 故一次读齐候选行、先校验总量、再按「需求日升序」逐行扣到打完为止。
        List<DemandManage> candidates = demandManageMapper.selectUncompletedDemands(productId, storeId);
        deductDemandRows(productId, storeId, packQty, candidates);
    }

    private void deductDemandRows(Long productId, Long storeId, BigDecimal packQty, List<DemandManage> candidates) {
        if (candidates.isEmpty()) {
            log.warn("[PACK-DEMAND-DEDUCT] 打包未匹配到未完成需求，跳过扣减 productId={} storeId={} packQty={}",
                productId, storeId, packQty);
            return;
        }
        // row53-BE：打包份数硬拦——本次打包量不得超过该门店剩余需求**总量**。
        // 先读校验负责给出带剩余数的友好报错，且在写任何一行之前就拦下（不依赖调用方事务回滚擦半截写入）；
        // 并发安全仍由 incrementShipped 的 DB 端上界守卫（累加 <= demand_quantity 原子判定）兜底。
        BigDecimal totalRemain = BigDecimal.ZERO;
        for (DemandManage d : candidates) {
            totalRemain = totalRemain.add(rowRemain(d));
        }
        if (packQty.compareTo(totalRemain) > 0) {
            throw new ServiceException("打包份数超过该需求剩余份数：剩余 "
                + totalRemain.stripTrailingZeros().toPlainString()
                + "，本次 " + packQty.stripTrailingZeros().toPlainString());
        }
        BigDecimal left = packQty;
        for (DemandManage demand : candidates) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal take = left.min(rowRemain(demand));
            if (take.signum() <= 0) {
                continue;
            }
            int rows = demandManageMapper.incrementShipped(demand.getId(), TENANT_V1, take);
            if (rows == 0) {
                // 上界守卫未命中：并发打包已把剩余份数吃掉（或需求行已删）→ 拒绝本次打包，整事务回滚。
                throw new ServiceException("打包份数超过该需求剩余份数（存在并发打包），请刷新需求后重试");
            }
            log.info("[PACK-DEMAND-DEDUCT] 打包即扣需求 demandId={} demandDate={} productId={} storeId={} take={} left={}",
                demand.getId(), demand.getDemandDate(), productId, storeId, take, left.subtract(take));
            left = left.subtract(take);
        }
    }

    /** 单条需求行的剩余量（demand_quantity − shipped_count，负数钳零）。 */
    private static BigDecimal rowRemain(DemandManage d) {
        BigDecimal qty = d.getDemandQuantity() == null ? BigDecimal.ZERO : d.getDemandQuantity();
        BigDecimal shipped = d.getShippedCount() == null ? BigDecimal.ZERO : d.getShippedCount();
        BigDecimal remain = qty.subtract(shipped);
        return remain.signum() < 0 ? BigDecimal.ZERO : remain;
    }

    /**
     * 产品单位是否为 KG（按重量计的散装产品，如筒子骨散装 kg）。
     *
     * <p>不区分大小写（客户明确要求），归一化后匹配 {@code kg} / {@code 公斤}；空 → false（按份数口径处理）。</p>
     */
    /**
     * 本条产出记录抵多少门店需求量（写 {@code demand_deduct_qty}，V6-R161）。
     *
     * <p>口径按<b>需求单位</b>而不是记录条数：KG 计量（kg / 公斤）的猪肉、干货一次称重只落 1 条记录，
     * 却把整行 kg 需求扣满，所以这条记录抵的是它自己的重量；其余都是计件单位（份 / 枚 / 头 / 盒 …），
     * 打包时已按件数拆成对应条数，一条就抵一件。礼盒不走这里 —— 它一条抵 N 盒，调用方直接传盒数。</p>
     *
     * @param productUnit 产出记录的产品单位
     * @param weightKg    本条记录的重量 kg（仅 KG 计量时用得上）
     * @return 抵扣量；KG 计量返重量（为空按 0），其余恒 1
     */
    private static BigDecimal demandDeductQtyOf(String productUnit, BigDecimal weightKg) {
        if (!isKgUnit(productUnit)) {
            return BigDecimal.ONE;
        }
        return weightKg != null ? weightKg : BigDecimal.ZERO;
    }

    static boolean isKgUnit(String unit) {
        if (unit == null) {
            return false;
        }
        String s = unit.trim().toLowerCase();
        return "kg".equals(s) || "公斤".equals(s);
    }

    /**
     * 规划本次 KG 称重要扣满<b>哪几行</b>门店需求（Kevin 2026-07-21 定的 KG 口径：一次称重 ≥ 需求即满足整单，
     * 只能重不能少）。在写任何产出记录<b>之前</b>调用 —— 产出记录条数要按这里规划出的行数拆。
     *
     * <p><b>为什么必须按行规划、而不是简单地扣一行或扣满一天</b>：门店同一天分批下单，会给同一产品落多行
     * 需求；打包台屏上的「剩余需求」（{@link DemandManageMapper#selectStoreDemandCopies}）是跨行求和，
     * 工人照着它一次称够多行的量是正常操作。但一条产出记录在出车清点时被绑死到<b>一行</b>需求
     * （{@code availableProductionWrapper} 只认 {@code demand_id IS NULL}），于是：</p>
     * <ul>
     *   <li>只扣一行 → 剩下的行永远备不齐，整店被「全有或全无」出车闸拦死，而页头满足率按<b>生产量</b>
     *       算仍是 100%，现场读数自相矛盾。</li>
     *   <li>扣满多行却只落 1 条记录 → 多出来的需求过了闸却无货可选，卡在车边（更糟：整店发一半）。</li>
     * </ul>
     * <p>所以这里规划出几行，上游就落几条产出记录，两边守恒。</p>
     *
     * <p><b>规划规则</b>（贪心、整行填，不做部分履约）：取候选行里<b>最早那个需求日</b>当天的行（候选下界是
     * {@code demand_date >= 今天}，甲方 r27「今天可以对明天的需求打包」，今天的车没发时明天的行也在候选里，
     * 不能一起算）；按序累加，本次称重还够填满下一行就把它整行填满，不够就停。</p>
     *
     * <p><b>下界与改动前逐字相同</b>：连<b>第一行</b>都填不满才抛「重量未满足需求，请处理后再试」。工人手上
     * 只有一头猪的量时照样能提交、照样扣满第一行，下次再打下一行 —— 不引入任何新的拒绝。</p>
     *
     * <p>非 KG 产品 / 礼盒组件（{@code deliver_dest='gift'}，履约在礼盒打包环节）→ 返回空。
     * 无匹配未完成需求 → 返回空（上游落 1 条记录、跳过扣减、不报错，保证无 demand 的场景不阻塞主链路）。</p>
     *
     * @param product     打包目标产品
     * @param storeId     门店 id（KG 非礼盒时必填）
     * @param weighedKg   本次称重（kg，与 demand_quantity 同量纲）
     * @param deliverDest 发送位置
     * @return 本次要扣满的需求行（需求日升序、同日 id 升序）；空 = 不扣需求
     */
    protected List<DemandManage> planKgDemandRows(ProductInfo product, Long storeId,
                                                  BigDecimal weighedKg, String deliverDest) {
        return planKgDemandRows(product, storeId, weighedKg, deliverDest, null);
    }

    private List<DemandManage> planKgDemandRows(ProductInfo product, Long storeId,
                                               BigDecimal weighedKg, String deliverDest, List<DemandManage> suppliedRows) {
        if (product == null || !isKgUnit(product.getProductUnit()) || weighedKg == null) {
            return List.of();
        }
        if (DELIVER_DEST_GIFT.equals(deliverDest)) {
            // 礼盒组件：不绑门店、不扣直接需求（履约在礼盒打包环节）
            return List.of();
        }
        if (storeId == null) {
            throw new ServiceException("请选择门店");
        }
        List<DemandManage> candidates = suppliedRows == null
            ? demandManageMapper.selectUncompletedDemands(product.getId(), storeId) : suppliedRows;
        if (candidates.isEmpty()) {
            return List.of();
        }
        // 普通打包仍只规划最早需求日；门店分割传入已校验的今日及以后窗口，须逐行扣完同一窗口。
        // candidates 已按 demand_date ASC, id ASC 排序。
        boolean spanDates = suppliedRows != null;
        // demand_date 理论非空（DDL NOT NULL），防御性取到 null 时退化为「只认首行」。
        LocalDate targetDate = candidates.get(0).getDemandDate();
        List<DemandManage> eligibleRows = new java.util.ArrayList<>();
        for (DemandManage d : candidates) {
            if (!spanDates && targetDate != null && !targetDate.equals(d.getDemandDate())) {
                break;
            }
            if (rowRemain(d).signum() > 0) {
                eligibleRows.add(d);
            }
            if (!spanDates && targetDate == null) {
                break;
            }
        }
        if (eligibleRows.isEmpty()) {
            // 窗口各行都已扣满（并发已履约）：不扣、不报错。
            return List.of();
        }
        if (weighedKg.compareTo(rowRemain(eligibleRows.get(0))) < 0) {
            // 连第一行都填不满 —— 与改动前同一条下界、同一句报错。
            throw new ServiceException("重量未满足需求，请处理后再试");
        }
        List<DemandManage> planned = new java.util.ArrayList<>();
        BigDecimal left = weighedKg;
        for (DemandManage d : eligibleRows) {
            BigDecimal remain = rowRemain(d);
            if (left.compareTo(remain) < 0) {
                // 剩下的重量填不满这一行 —— KG 不做部分履约（填一半的行仍会卡住出车闸），到此为止。
                break;
            }
            planned.add(d);
            left = left.subtract(remain);
        }
        if (left.signum() > 0) {
            log.warn("[PACK-DEMAND-DEDUCT-KG] 称重富余未计入需求（不足以再填满下一行）productId={} storeId={} weighedKg={} 已规划行数={} 富余={}",
                product.getId(), storeId, weighedKg, planned.size(), left);
        }
        return planned;
    }

    /**
     * 把 {@link #planKgDemandRows} 规划好的需求行逐行扣满。
     *
     * <p>每行扣该行剩余量（{@link #rowRemain}），DB 端上界守卫（{@code shipped_count + take <= demand_quantity}）
     * 恒成立 → 该行备齐。守卫未命中（affected==0，并发已履约或需求行已删）→ 抛 {@link ServiceException}
     * 触发整事务回滚（本次产出记录一并撤销），不留半截写入。</p>
     *
     * @param plannedRows {@link #planKgDemandRows} 的返回值（空 = 不扣）
     * @param productId   打包目标产品 id（日志用）
     * @param storeId     门店 id（日志用）
     * @param weighedKg   本次称重（日志用）
     */
    protected void deductKgPlannedRows(List<DemandManage> plannedRows, Long productId,
                                       Long storeId, BigDecimal weighedKg) {
        if (plannedRows == null || plannedRows.isEmpty()) {
            log.warn("[PACK-DEMAND-DEDUCT-KG] KG 打包未匹配到未完成需求，跳过扣减 productId={} storeId={} weighedKg={}",
                productId, storeId, weighedKg);
            return;
        }
        for (DemandManage demand : plannedRows) {
            BigDecimal take = rowRemain(demand);
            if (take.signum() <= 0) {
                continue;
            }
            int rows = demandManageMapper.incrementShipped(demand.getId(), TENANT_V1, take);
            if (rows == 0) {
                // 并发履约已把剩余量吃掉（或需求行已删）→ 拒绝本次打包，整事务回滚。
                throw new ServiceException("需求已被并发履约，请刷新后重试");
            }
            log.info("[PACK-DEMAND-DEDUCT-KG] KG 打包扣满需求 demandId={} demandDate={} productId={} storeId={} weighedKg={} take={} affected={}",
                demand.getId(), demand.getDemandDate(), productId, storeId, weighedKg, take, rows);
        }
    }

    /**
     * 肉品打包原材料库存校验 + 原子扣减 + 写消耗流水（猪肉全闭环 Part I P8）。
     *
     * <p>触发条件（同时满足）：</p>
     * <ul>
     *   <li>目标产品 {@code belong_type='pork'}（仅肉品打包；干货/果蔬/其他业态 dry 打包不进此分支）</li>
     *   <li>目标产品配了 {@code product_material}（自引用 FK → 原材料产品 id）；未配则降级跳过校验，不阻塞</li>
     * </ul>
     *
     * <p>校验：生产重量（{@code produceWeight}）> 原材料当前库存合计 → 抛 {@link ServiceException}（前端弹窗禁止）。
     * 扣减：取原材料库存最多的库位（{@link LocationStockMapper#selectDefaultLocationByProduct}），
     * 用 {@link LocationStockMapper#deductByProductLocation}（{@code product_stock>=deductQty} 行锁原子扣减）。
     * 行锁 affected==0（并发抢扣 / 单库位不足）→ 抛 ServiceException 触发整事务回滚。
     * 同步写 {@code pack_consume} 出库流水（参 {@code submitGiftPack} 组件消耗范式）。</p>
     *
     * @param product       目标打包产品（肉品 SKU）
     * @param produceWeight 本次生产重量（即原材料消耗量，kg）
     * @param userId        操作人
     * @param now           操作时间
     */
    protected void deductPorkMaterialIfConfigured(ProductInfo product, BigDecimal produceWeight,
                                                  Long userId, Date now) {
        if (!BELONG_TYPE_PORK.equals(product.getBelongType()) || product.getProductMaterial() == null) {
            return;
        }
        // doc/14 §1：肉品打包消耗 = 来源 inhouse（consumeInhouse 按实重部分扣减，与果蔬同口径），
        // 不再二次扣原材料 location_stock——原材料经分割/领用进 inhouse，本就不在 location_stock，
        // 旧的 location_stock 扣减对「成品配 product_material」的肉品会双扣或误拦。仅留观测性 warn。
        log.warn("[PORK-PACK] 肉品成品配了 product_material，消耗走来源 inhouse（不扣原材料 location_stock）productId={} material={}",
            product.getId(), product.getProductMaterial());
    }

    /**
     * 果蔬打包来源原材料库存校验（V4，果疏产品全流程处理.docx；仅校验、不扣减）。
     *
     * <p>触发条件（同时满足）：</p>
     * <ul>
     *   <li>目标产品 {@code belong_type='vegetable'}（仅果蔬打包；其他业态走各自分支不进此校验）</li>
     *   <li>目标产品配了 {@code product_material}（FK → 来源原材料果蔬产品 id）；未配则降级跳过校验，不阻塞（log.warn）</li>
     * </ul>
     *
     * <p>校验规则（doc 原文「领用果蔬重量 &lt; 打包成品重量 → 拦截禁止」）：来源原材料当前库存合计
     * &lt; 本次打包成品重量（{@code produceWeight}）→ 抛 {@link ServiceException}（前端弹窗禁止）。</p>
     *
     * <p>与 pork 链 {@link #deductPorkMaterialIfConfigured} 的区别：果蔬<b>只拦截不扣减</b>——
     * 来源消耗沿用 {@link #consumeInhouse}（整 row 软删 inhouse），此处再扣会重复扣减。</p>
     *
     * @param product       目标打包产品（果蔬成品 SKU）
     * @param produceWeight 本次打包成品重量 kg
     */
    protected void checkVegMaterialIfConfigured(ProductInfo product, BigDecimal produceWeight) {
        if (!BELONG_TYPE_VEGETABLE.equals(product.getBelongType()) || product.getProductMaterial() == null) {
            if (BELONG_TYPE_VEGETABLE.equals(product.getBelongType()) && product.getProductMaterial() == null) {
                log.warn("[VEG-PACK-V4] 果蔬成品未配 product_material（关联原材料），跳过库存校验 productId={} name={}",
                    product.getId(), product.getProductName());
            }
            return;
        }
        // doc/14 §1：领用已把原材料从冷库(location_stock)转入待打包(inhouse)，故此处不再以冷库余额硬拦截
        // （否则会错误拦下"已领用但冷库已扣减"的合法打包）。真正的防超扣口径 = 来源 inhouse 余量，
        // 由 consumeInhouse 的 deductWeightById 行锁原子保证；此处仅留观测性 warn。
        Long materialProductId = product.getProductMaterial();
        BigDecimal materialStock = sumProductStock(materialProductId);
        if (materialStock.compareTo(produceWeight) < 0) {
            log.warn("[VEG-PACK] 原材料冷库余额({}) < 打包成品重量({})，按 inhouse 余量口径继续（doc/14 §1）materialProductId={}",
                materialStock.stripTrailingZeros().toPlainString(),
                produceWeight.stripTrailingZeros().toPlainString(), materialProductId);
        }
    }

    /**
     * BigDecimal 空兜底为 0（mapper COALESCE 已兜，叠加防御保证日损耗减法不 NPE）。
     */
    private static BigDecimal nullSafeStock(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    @Override
    public Map<String, BigDecimal> listMaterialStock(List<Long> productIds) {
        Map<String, BigDecimal> result = new HashMap<>();
        if (productIds == null || productIds.isEmpty()) {
            return result;
        }
        Set<Long> ids = productIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return result;
        }
        // 一次 IN 批查成品（原逐个 selectById + sumProductStock 是 N+1：46 个 SKU = 92 次往返，
        // 实测 20s+ 把打包页刷新按钮锁死，见 sumMaterialStockBatch 注释）
        List<ProductInfo> products = productInfoMapper.selectBatchIds(ids);
        Map<Long, Long> productToMaterial = new HashMap<>();
        for (ProductInfo product : products) {
            // 未配 product_material 的成品不进 Map（前端展示 '—'，不参与校验）；产品库为空时整体返空 Map
            if (product == null || product.getProductMaterial() == null) {
                continue;
            }
            productToMaterial.put(product.getId(), product.getProductMaterial());
        }
        if (productToMaterial.isEmpty()) {
            return result;
        }
        // 一次 GROUP BY 拿全部原材料库存合计（口径同打包校验/扣减 sumProductStock）
        Map<Long, BigDecimal> materialStock = sumMaterialStockBatch(new java.util.HashSet<>(productToMaterial.values()));
        productToMaterial.forEach((productId, materialId) ->
            // 无库存行的原材料按 0 返（与单条 sumProductStock 的 BigDecimal.ZERO 兜底一致）
            result.put(String.valueOf(productId), materialStock.getOrDefault(materialId, BigDecimal.ZERO)));
        return result;
    }

    /**
     * 批量聚合多个产品的当前库存合计（未软删行 {@code SUM(product_stock)} GROUP BY product_id）。
     *
     * <p>口径与单条 {@link #sumProductStock} 完全一致，只是把 N 次往返压成 1 次；
     * 无库存行的产品不在返回 Map 中，由调用方按 {@link BigDecimal#ZERO} 兜底。</p>
     *
     * @param materialProductIds 原材料产品 id 集合（非空）
     * @return materialProductId -&gt; 库存合计
     */
    protected Map<Long, BigDecimal> sumMaterialStockBatch(Set<Long> materialProductIds) {
        Map<Long, BigDecimal> stock = new HashMap<>();
        if (materialProductIds == null || materialProductIds.isEmpty()) {
            return stock;
        }
        // @TableLogic 自动附加 del_flag='0'，多租户拦截器附加 tenant_id（口径与 sumProductStock 的 selectList 一致）
        List<Map<String, Object>> rows = locationStockMapper.selectMaps(
            new QueryWrapper<LocationStock>()
                .select("product_id AS productId", "SUM(product_stock) AS totalStock")
                .in("product_id", materialProductIds)
                .groupBy("product_id"));
        for (Map<String, Object> row : rows) {
            Object pid = row.get("productId");
            Object total = row.get("totalStock");
            if (pid == null || total == null) {
                continue;
            }
            stock.put(Long.valueOf(pid.toString()), new BigDecimal(total.toString()));
        }
        return stock;
    }

    @Override
    public Map<String, Integer> listPackedCount(List<Long> productIds) {
        Map<String, Integer> result = new HashMap<>();
        if (productIds == null || productIds.isEmpty()) {
            return result;
        }
        List<Long> ids = productIds.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
        if (ids.isEmpty()) {
            return result;
        }
        for (Map<String, Object> row : baseMapper.selectTodayPackedCount(ids)) {
            Object pid = row.get("productId");
            Object cnt = row.get("cnt");
            if (pid != null && cnt != null) {
                result.put(String.valueOf(pid), ((Number) cnt).intValue());
            }
        }
        return result;
    }

    @Override
    public Set<String> listPackedDoneProductIds(List<Long> productIds) {
        Set<String> done = new java.util.HashSet<>();
        if (productIds == null || productIds.isEmpty()) {
            return done;
        }
        List<Long> ids = productIds.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
        if (ids.isEmpty()) {
            return done;
        }
        // 今天「按门店已打包份数」：productId -> (storeId -> packedCnt)
        Map<Long, Map<Long, Integer>> packedByStore = new HashMap<>();
        for (Map<String, Object> row : baseMapper.selectTodayPackedCountByStore(ids)) {
            Object pid = row.get("productId");
            Object sid = row.get("storeId");
            Object cnt = row.get("cnt");
            if (pid == null || sid == null || cnt == null) {
                continue;
            }
            packedByStore
                .computeIfAbsent(((Number) pid).longValue(), k -> new HashMap<>())
                .put(((Number) sid).longValue(), ((Number) cnt).intValue());
        }
        // 逐产品判定：每个「未发货需求份数>0」的门店都被打满 → 完成；无未发货门店需求 → 不完成
        LocalDate today = LocalDate.now(PACK_TODAY_ZONE);
        for (Long productId : ids) {
            // 与上方「今天已打包份数」同口径：只比当天确认门店需求（packedDone 判定整门店是否打满）。
            List<StoreDemandCopiesVo> demands = demandManageMapper.selectStoreDemandCopies(productId, today);
            if (demands == null || demands.isEmpty()) {
                continue;
            }
            Map<Long, Integer> packed = packedByStore.getOrDefault(productId, Map.of());
            boolean allStoresDone = true;
            for (StoreDemandCopiesVo d : demands) {
                if (d.getStoreId() == null || d.getCopies() == null) {
                    continue;
                }
                // 需求份数：份数为份（整数语义），向上取整防 2.0001 类边界把整门店判漏（与前端 Math.round 展示口径对齐）
                int needCopies = (int) Math.ceil(d.getCopies().doubleValue());
                if (needCopies <= 0) {
                    continue;
                }
                int packedToStore = packed.getOrDefault(d.getStoreId(), 0);
                if (packedToStore < needCopies) {
                    allStoresDone = false;
                    break;
                }
            }
            if (allStoresDone) {
                done.add(String.valueOf(productId));
            }
        }
        return done;
    }

    @Override
    public Map<String, String> listPackedWeight(List<Long> productIds) {
        Map<String, String> result = new HashMap<>();
        if (productIds == null || productIds.isEmpty()) {
            return result;
        }
        List<Long> ids = productIds.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
        if (ids.isEmpty()) {
            return result;
        }
        for (Map<String, Object> row : baseMapper.selectPackedWeight(ids)) {
            Object pid = row.get("productId");
            Object weight = row.get("weight");
            if (pid == null || weight == null) {
                continue;
            }
            // SUM(product_weight) DECIMAL → BigDecimal；以字符串透传保留精度（key 雪花 id 也用 String 防丢精度）
            BigDecimal w = weight instanceof BigDecimal bd ? bd : new BigDecimal(weight.toString());
            result.put(String.valueOf(pid), w.stripTrailingZeros().toPlainString());
        }
        return result;
    }

    /**
     * 肉品、果蔬打包实称校验：{@code material_num} 作为单包规则重量（kg），
     * 口径<b>非对称</b>——只能大于不能小于（邓博 2026-07-30 产品测试后确认）：
     *
     * <ul>
     *   <li>实称 &lt; rule → <b>硬拒</b>，不给「继续」（短斤少两不能发出去）。异常文案<b>不带</b>
     *       {@link #PACK_MEASURE_DEVIATION_MARKER}，前端匹配不到标识 → 普通报错、无二次确认；
     *       {@code allowOverMeasure} 对这一支<b>无效</b>，绕不过去。</li>
     *   <li>实称 ∈ [rule, rule×{@code 1.03}] → 直接通过。</li>
     *   <li>实称 &gt; rule×{@code 1.03} → 只提示，走<b>二次确认</b>：抛带
     *       {@link #PACK_MEASURE_DEVIATION_MARKER} 的异常，前端弹确认框后带
     *       {@code allowOverMeasure=true} 重提即放行（多给一点可以发，硬拒会卡死打包台）。</li>
     *   <li>未配规则（{@code material_num} 空 / ≤0）或实称为空 → 不校验。</li>
     * </ul>
     */
    private void validatePackMeasureRule(ProductInfo product, BigDecimal actualWeight, Boolean allowOverMeasure) {
        validateMeasuredWeight(product.getMaterialNum(), actualWeight, allowOverMeasure, "打包规则");
    }

    private void validateMeasuredWeight(BigDecimal rule, BigDecimal actualWeight, Boolean allowOverMeasure, String ruleName) {
        if (rule == null || rule.signum() <= 0 || actualWeight == null) {
            return;
        }
        String actualTxt = actualWeight.stripTrailingZeros().toPlainString();
        String ruleTxt = rule.stripTrailingZeros().toPlainString();
        // ① 低于规则重量 -> 硬拒（allowOverMeasure 也放不过去）
        if (actualWeight.compareTo(rule) < 0) {
            throw new ServiceException("实称 " + actualTxt + "kg 低于" + ruleName + " " + ruleTxt
                + "kg，不能少于规则重量，请重新称重", 400);
        }
        // ② 落在 [rule, rule×1.03] -> 通过
        if (actualWeight.compareTo(rule.multiply(PACK_MEASURE_UPPER_FACTOR)) <= 0) {
            return;
        }
        // ③ 超出上限 -> 提示 + 二次确认可继续
        if (Boolean.TRUE.equals(allowOverMeasure)) {
            log.warn("[WMS-PACK-001] 实称超{} {}%（操作员已确认放行）actualWeight={}kg rule={}kg",
                ruleName, PACK_MEASURE_OVER_TOLERANCE_PERCENT, actualTxt, ruleTxt);
            return;
        }
        throw new ServiceException("实称 " + actualTxt + "kg 比" + ruleName + " " + ruleTxt + "kg "
            + PACK_MEASURE_DEVIATION_MARKER + "，确认继续？", 400);
    }

    /**
     * 聚合某产品当前库存合计（未软删行 SUM(product_stock)；无行返 BigDecimal.ZERO）。
     */
    protected BigDecimal sumProductStock(Long productId) {
        return locationStockMapper.selectList(
                new LambdaQueryWrapper<LocationStock>()
                    .select(LocationStock::getProductStock)
                    .eq(LocationStock::getProductId, productId))
            .stream()
            .map(LocationStock::getProductStock)
            .filter(Objects::nonNull)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * 生成 produce_no：{@code yyMMdd + 4 位每日序号}（生产编码规则，例 2605120001）。
     *
     * <p>全部打包/出库生码共用一个每日计数器（{@link BizCodeType#PRODUCE_NO} 规则 daily_reset=1，
     * 当日从 0001 起算），不再按业态前缀分桶。{@code belongType} 参数保留兼容各调用方，当前不参与编码。
     * Redisson 锁 + 序号表 UNIQUE 双保护。</p>
     */
    protected String generateProduceNo(String belongType) {
        return bizCodeGenerator.generate(BizCodeType.PRODUCE_NO, Map.of());
    }

    /**
     * admin 查询条件构造。
     */
    private LambdaQueryWrapper<ProductProduction> buildWrapper(ProductProductionQuery query) {
        LambdaQueryWrapper<ProductProduction> w = new LambdaQueryWrapper<>();
        if (query == null) {
            return w.orderByDesc(ProductProduction::getId);
        }
        w.eq(StringUtils.isNotBlank(query.getProduceNo()),  ProductProduction::getProduceNo, query.getProduceNo())
            .like(StringUtils.isNotBlank(query.getProductName()), ProductProduction::getProductName, query.getProductName())
            .eq(query.getProductId() != null,    ProductProduction::getProductId, query.getProductId())
            .eq(query.getProductType() != null,  ProductProduction::getProductType, query.getProductType())
            .apply(StringUtils.isNotBlank(query.getProductSort()),
                "CAST(product_sort AS CHAR) LIKE CONCAT('%', {0}, '%')", query.getProductSort())
            .eq(StringUtils.isNotBlank(query.getPackStatus()), ProductProduction::getPackStatus, query.getPackStatus())
            .eq(StringUtils.isNotBlank(query.getEarNo()), ProductProduction::getEarNo, query.getEarNo())
            .eq(query.getPlotId() != null, ProductProduction::getPlotId, query.getPlotId())
            .eq(query.getStoreId() != null, ProductProduction::getStoreId, query.getStoreId());
        // 产品品类（belong_type）不在 product_production 列上，经 product_id 子查询过滤 product_info 维度。
        // R70 多选：belongTypes 非空 → 子查询 IN；否则 fallback 单值 belongType = ...（mp / 其他单值调用方）。
        boolean hasBelongTypes = query.getBelongTypes() != null && !query.getBelongTypes().isEmpty();
        if (hasBelongTypes) {
            // 用 MP 占位符 {0},{1}... 防注入（与本文件其他 .apply 同范式，参数化下推）
            List<String> bts = query.getBelongTypes();
            String placeholders = java.util.stream.IntStream.range(0, bts.size())
                .mapToObj(i -> "{" + i + "}")
                .collect(Collectors.joining(","));
            w.apply("product_id IN (SELECT id FROM t_warehouse_product_info WHERE belong_type IN ("
                + placeholders + ") AND del_flag = '0')", bts.toArray());
        } else {
            w.apply(StringUtils.isNotBlank(query.getBelongType()),
                "product_id IN (SELECT id FROM t_warehouse_product_info WHERE belong_type = {0} AND del_flag = '0')",
                query.getBelongType());
        }
        w
            // 是否存在损坏（导出沿用主列表 hasDamage 口径：作用到逐件 is_damaged）
            .eq(query.getHasDamage() != null, ProductProduction::getIsDamaged, query.getHasDamage())
            .eq(query.getIsDamaged() != null, ProductProduction::getIsDamaged, query.getIsDamaged())
            .apply(query.getProduceDate() != null, "DATE(produce_date) = DATE({0})", query.getProduceDate())
            // 生产日期范围（主列表导出按 produceDateFrom/To 过滤逐件，与列表可见行口径一致）
            .apply(query.getProduceDateFrom() != null, "DATE(produce_date) >= DATE({0})", query.getProduceDateFrom())
            .apply(query.getProduceDateTo() != null, "DATE(produce_date) <= DATE({0})", query.getProduceDateTo())
            .ge(query.getProduceTimeFrom() != null, ProductProduction::getProduceTime, query.getProduceTimeFrom())
            .le(query.getProduceTimeTo() != null,   ProductProduction::getProduceTime, query.getProduceTimeTo())
            .orderByDesc(ProductProduction::getProduceTime)
            .orderByDesc(ProductProduction::getId);
        return w;
    }

    /** 批量回填产品主数据属性，供产品明细按实际成品/原材料控制操作。 */
    private void fillProductAttributes(List<ProductProductionVo> rows) {
        Set<Long> productIds = rows.stream().map(ProductProductionVo::getProductId)
            .filter(Objects::nonNull).collect(Collectors.toSet());
        if (productIds.isEmpty()) {
            return;
        }
        Map<Long, ProductInfo> products = productInfoMapper.selectList(new LambdaQueryWrapper<ProductInfo>()
                .select(ProductInfo::getId, ProductInfo::getProductAttr).in(ProductInfo::getId, productIds))
            .stream().collect(Collectors.toMap(ProductInfo::getId, product -> product, (a, b) -> a));
        for (ProductProductionVo row : rows) {
            ProductInfo product = products.get(row.getProductId());
            row.setProductAttr(product == null ? null : product.getProductAttr());
        }
    }

    /**
     * 批量回填 plotName / storeName / materialName / materialUnit（按 store_id / plot_id / material_id 跨域 IN 查，无 N+1）。
     *
     * <p>所属门店 / 来源地块列把 ID 显示成名称：store_id → {@code t_md_store.store_name}
     * （StoreMapper 在 ruoyi-djs-common），plot_id → {@code t_plant_plot_info.plot_name}
     * （PlotInfoMapper 在 ruoyi-djs-plant，warehouse 模块已依赖）。原材料名称 / 单位：material_id →
     * {@code t_warehouse_product_info.product_name / product_unit}（同模块 ProductInfoMapper，一次 IN 查回填两列）。</p>
     *
     * <p>「是否到货确认」读侧派生（邓博 row15）：落库列 {@code is_arrival_confirm} 无写 1 入口（打包创建恒 0），
     * 权威源 = 所属需求单 {@code t_warehouse_demand_manage.received_time}（admin 门店需求「确认到货」写入，
     * 与门店需求 ARRIVED 状态同源）。demand_id 空（礼盒组件 / 未清点行等）保持落库值显「否」。</p>
     */
    private void fillJoinNames(List<ProductProductionVo> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        Set<Long> storeIds = rows.stream()
            .map(ProductProductionVo::getStoreId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Set<Long> plotIds = rows.stream()
            .map(ProductProductionVo::getPlotId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Set<Long> materialIds = rows.stream()
            .map(ProductProductionVo::getMaterialId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Set<Long> demandIds = rows.stream()
            .map(ProductProductionVo::getDemandId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());

        Map<Long, String> storeNameMap = storeIds.isEmpty() ? Map.of()
            : storeMapper.selectList(new LambdaQueryWrapper<Store>()
                    .select(Store::getId, Store::getStoreName)
                    .in(Store::getId, storeIds))
                .stream().collect(Collectors.toMap(Store::getId, Store::getStoreName, (a, b) -> a));
        List<PlotInfo> plotInfos = plotIds.isEmpty() ? List.of()
            : plotInfoMapper.selectList(new LambdaQueryWrapper<PlotInfo>()
                    .select(PlotInfo::getId, PlotInfo::getPlotName, PlotInfo::getPlotCode)
                    .in(PlotInfo::getId, plotIds));
        Map<Long, String> plotNameMap = plotInfos.stream()
            .filter(pi -> pi.getPlotName() != null)
            .collect(Collectors.toMap(PlotInfo::getId, PlotInfo::getPlotName, (a, b) -> a));
        Map<Long, String> plotCodeMap = plotInfos.stream()
            .filter(pi -> pi.getPlotCode() != null)
            .collect(Collectors.toMap(PlotInfo::getId, PlotInfo::getPlotCode, (a, b) -> a));
        // 原材料名称 + 单位：material_id → product_info.product_name / product_unit（同模块表，一次 IN 查回填两列）
        List<ProductInfo> materialInfos = materialIds.isEmpty() ? List.of()
            : productInfoMapper.selectList(new LambdaQueryWrapper<ProductInfo>()
                    .select(ProductInfo::getId, ProductInfo::getProductName, ProductInfo::getProductUnit)
                    .in(ProductInfo::getId, materialIds));
        Map<Long, String> materialNameMap = materialInfos.stream()
            .filter(pi -> pi.getProductName() != null)
            .collect(Collectors.toMap(ProductInfo::getId, ProductInfo::getProductName, (a, b) -> a));
        Map<Long, String> materialUnitMap = materialInfos.stream()
            .filter(pi -> pi.getProductUnit() != null)
            .collect(Collectors.toMap(ProductInfo::getId, ProductInfo::getProductUnit, (a, b) -> a));
        // 到货确认派生源：demand_id → demand.received_time（一次 IN 查，只取已收货的，无 N+1）
        Map<Long, LocalDateTime> demandReceivedMap = demandIds.isEmpty() ? Map.of()
            : demandManageMapper.selectList(new LambdaQueryWrapper<DemandManage>()
                    .select(DemandManage::getId, DemandManage::getReceivedTime)
                    .in(DemandManage::getId, demandIds)
                    .isNotNull(DemandManage::getReceivedTime))
                .stream().collect(Collectors.toMap(DemandManage::getId, DemandManage::getReceivedTime, (a, b) -> a));

        for (ProductProductionVo vo : rows) {
            if (vo.getStoreId() != null) {
                vo.setStoreName(storeNameMap.get(vo.getStoreId()));
            }
            if (vo.getPlotId() != null) {
                vo.setPlotName(plotNameMap.get(vo.getPlotId()));
                vo.setPlotCode(plotCodeMap.get(vo.getPlotId()));
            }
            if (vo.getMaterialId() != null) {
                vo.setMaterialName(materialNameMap.get(vo.getMaterialId()));
                vo.setMaterialUnit(materialUnitMap.get(vo.getMaterialId()));
            }
            if (vo.getDemandId() != null) {
                LocalDateTime received = demandReceivedMap.get(vo.getDemandId());
                if (received != null) {
                    vo.setIsArrivalConfirm(1);
                    vo.setArrivalConfirmTime(Date.from(received.atZone(PACK_TODAY_ZONE).toInstant()));
                }
            }
        }
    }

}
