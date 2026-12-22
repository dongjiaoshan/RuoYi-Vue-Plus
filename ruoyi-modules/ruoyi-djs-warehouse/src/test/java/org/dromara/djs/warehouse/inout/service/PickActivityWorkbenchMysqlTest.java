package org.dromara.djs.warehouse.inout.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.apache.ibatis.mapping.Environment;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.DictService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.djs.common.encoder.BizCodeType;
import org.dromara.djs.common.encoder.IBizCodeGenerator;
import org.dromara.djs.common.image.service.ImageUrlResolver;
import org.dromara.djs.plant.activity.mapper.PlantActivityAllocationMapper;
import org.dromara.djs.plant.activity.mapper.PlantActivityMapper;
import org.dromara.djs.plant.activity.mapper.PlantActivityTeamMapper;
import org.dromara.djs.plant.activity.service.IPlantActivityService;
import org.dromara.djs.plant.activity.service.impl.PlantActivityServiceImpl;
import org.dromara.djs.plant.crop.domain.vo.CropProductVo;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.crop.service.ICropProductService;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.dromara.djs.plant.pick.domain.bo.PickToggleActivityBo;
import org.dromara.djs.plant.pick.mapper.PickPlanMapper;
import org.dromara.djs.plant.pick.service.IPickPlanService;
import org.dromara.djs.plant.pick.service.impl.PickPlanServiceImpl;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.dromara.djs.plant.team.mapper.PlantWorkTeamMapper;
import org.dromara.djs.warehouse.veg.domain.bo.ProcessSubmitBo;
import org.dromara.djs.warehouse.veg.domain.vo.VegPlotDetailVo;
import org.dromara.djs.plant.team.domain.vo.PlantWorkTeamVo;
import org.dromara.djs.plant.team.service.IPlantWorkTeamService;
import org.dromara.djs.plant.team.service.PlantTeamLinkService;
import org.dromara.djs.warehouse.flow.mapper.StockFlowMapper;
import org.dromara.djs.warehouse.inout.controller.VegInoutWorkbenchController;
import org.dromara.djs.warehouse.inout.domain.bo.PickActivitySaleBo;
import org.dromara.djs.warehouse.inout.domain.bo.VegInActivitySubmitBo;
import org.dromara.djs.warehouse.inout.domain.bo.VegInFinishBo;
import org.dromara.djs.warehouse.inout.domain.bo.VegInSubmitBo;
import org.dromara.djs.warehouse.inout.domain.vo.VegInPlotVo;
import org.dromara.djs.warehouse.inout.mapper.VegInoutWorkbenchMapper;
import org.dromara.djs.warehouse.location.domain.LocationInfo;
import org.dromara.djs.warehouse.location.mapper.LocationInfoMapper;
import org.dromara.djs.warehouse.loss.service.ILossFlowService;
import org.dromara.djs.warehouse.product.domain.ProductInfo;
import org.dromara.djs.warehouse.product.mapper.ProductInfoMapper;
import org.dromara.djs.warehouse.stock.mapper.LocationStockMapper;
import org.dromara.djs.warehouse.veg.mapper.FeedLogMapper;
import org.dromara.djs.warehouse.veg.mapper.HandleRecordMapper;
import org.dromara.djs.warehouse.veg.mapper.HandleRecordTeamMapper;
import org.dromara.djs.warehouse.veg.mapper.PlantingRecordMapper;
import org.dromara.djs.warehouse.veg.mapper.VegetableHandleMapper;
import org.dromara.djs.warehouse.veg.service.IVegetableHandleService;
import org.dromara.djs.warehouse.veg.service.impl.VegetableHandleServiceImpl;
import org.dromara.djs.warehouse.vegout.service.IVegOutService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.MockedStatic;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 在独立 MySQL 上运行真实 Mapper 和 Spring 事务，主数据访问使用固定样例。 */
@Tag("local")
@Tag("dev")
@EnabledIfEnvironmentVariable(named = "DJS_G3B_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:3316/mysql")
class PickActivityWorkbenchMysqlTest {
    private static final Path ROOT = Path.of("../..");
    private static final Path MIGRATIONS = ROOT.resolve("ruoyi-admin/src/main/resources/db/migration");
    private static final BigDecimal WEIGHT = new BigDecimal("6.002");
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Shanghai"));

    private JdbcTemplate server;
    private JdbcTemplate db;
    private String schema;
    private MockedStatic<LoginHelper> login;
    private VegInoutWorkbenchService workbench;
    private IVegetableHandleService warehouse;
    private IPickPlanService pickPlan;
    private MockMvc mvc;
    private ICropProductService cropProducts;
    private ProductInfoMapper products;
    private LocationInfoMapper locations;

    @BeforeEach
    void setup() throws IOException {
        String url = System.getenv("DJS_G3B_MYSQL_URL");
        String password = System.getenv("DJS_G3B_MYSQL_PASSWORD");
        server = new JdbcTemplate(new DriverManagerDataSource(url, "root", password));
        schema = "g3b_" + Long.toUnsignedString(System.nanoTime());
        server.execute("CREATE DATABASE " + schema);
        var dataSource = new DriverManagerDataSource(url.replace("/mysql", "/" + schema), "root", password);
        db = new JdbcTemplate(dataSource);
        createTables();
        seed();

        var config = new MybatisConfiguration(new Environment("g3b", new SpringManagedTransactionFactory(), dataSource));
        config.setMapUnderscoreToCamelCase(true);
        for (Class<?> mapper : List.of(CropInfoMapper.class, PlantDetailsMapper.class, PlantActivityMapper.class,
            PlantActivityAllocationMapper.class, PlantActivityTeamMapper.class, VegInoutWorkbenchMapper.class,
            StockFlowMapper.class, LocationStockMapper.class, VegetableHandleMapper.class,
            PlantingRecordMapper.class, HandleRecordMapper.class, HandleRecordTeamMapper.class)) {
            config.addMapper(mapper);
        }
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var tx = new DataSourceTransactionManager(dataSource);
        var cropMapper = session.getMapper(CropInfoMapper.class);
        var detailsMapper = session.getMapper(PlantDetailsMapper.class);
        var teams = new PlantTeamLinkService(null, null, session.getMapper(PlantActivityTeamMapper.class));
        var plant = proxy(IPlantActivityService.class, new PlantActivityServiceImpl(
            session.getMapper(PlantActivityMapper.class), cropMapper, detailsMapper,
            session.getMapper(PlantActivityAllocationMapper.class), teams), tx);

        cropProducts = mock(ICropProductService.class);
        var product = new CropProductVo();
        product.setProductId(200L);
        product.setProductName("黄瓜");
        when(cropProducts.primaryProductId(10L)).thenReturn(200L);
        when(cropProducts.listByCrop(10L)).thenReturn(List.of(product));
        products = mock(ProductInfoMapper.class);
        var productInfo = new ProductInfo();
        productInfo.setProductName("黄瓜");
        productInfo.setProductUnit("kg");
        when(products.selectById(200L)).thenReturn(productInfo);
        locations = mock(LocationInfoMapper.class);
        var location = new LocationInfo();
        location.setId(6L);
        when(locations.selectOne(any())).thenReturn(location);
        var codes = mock(IBizCodeGenerator.class);
        var flowSequence = new AtomicInteger();
        when(codes.generate(eq(BizCodeType.STOCK_FLOW_NO), anyMap())).thenAnswer(call -> "G3B" + flowSequence.incrementAndGet());
        var images = mock(ImageUrlResolver.class);
        when(images.resolveList(any())).thenAnswer(call -> {
            List<ImageUrlResolver.Item> items = call.getArgument(0);
            return items.stream().map(item -> "test-image").toList();
        });
        var teamService = mock(IPlantWorkTeamService.class);
        var team = new PlantWorkTeamVo();
        team.setId(31L);
        when(teamService.queryList(any())).thenReturn(List.of(team));

        warehouse = proxy(IVegetableHandleService.class, new VegetableHandleServiceImpl(
            session.getMapper(VegetableHandleMapper.class), session.getMapper(HandleRecordMapper.class),
            session.getMapper(HandleRecordTeamMapper.class), session.getMapper(PlantingRecordMapper.class),
            session.getMapper(StockFlowMapper.class), locations, codes, images, cropMapper, mock(FeedLogMapper.class),
            detailsMapper, session.getMapper(LocationStockMapper.class), products, mock(ILossFlowService.class),
            plant, cropProducts, teamService), tx);
        pickPlan = proxy(IPickPlanService.class, new PickPlanServiceImpl(mock(PickPlanMapper.class), detailsMapper,
            cropMapper, mock(PlotInfoMapper.class), mock(PlantWorkTeamMapper.class), teams, images), tx);
        workbench = new VegInoutWorkbenchService(warehouse, mock(IVegOutService.class), teamService, locations,
            session.getMapper(VegInoutWorkbenchMapper.class), mock(DictService.class), cropProducts, images);
        mvc = MockMvcBuilders.standaloneSetup(new VegInoutWorkbenchController(workbench, mock(VegOutFinishService.class))).build();
        login = mockStatic(LoginHelper.class);
        login.when(LoginHelper::getUserId).thenReturn(88L);
    }

    @AfterEach
    void cleanup() {
        if (login != null) {
            login.close();
        }
        if (server != null && schema != null) {
            server.execute("DROP DATABASE IF EXISTS " + schema);
        }
    }

    @Test
    void saleWritesOnlyOneActivityAndSplitsTheWeightUsingCurrentBatchTeams() throws Exception {
        db.update("""
            INSERT INTO t_plant_plant_activity
                (tenant_id, crop_id, activity_date, daily_weight, pick_weight, pick_dest)
            VALUES ('1001', 10, ?, 8, 8, 'sale'),
                   ('1001', 10, ?, 9, 9, 'sale'),
                   ('1001', 10, ?, 7, 7, 'veg_fresh'),
                   ('1002', 10, ?, 6, 6, 'sale')
            """, TODAY, TODAY.minusDays(1), TODAY, TODAY);

        mvc.perform(post("/djs/warehouse/inout/veg/pick-activity/sale").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"cropId":"10","weight":"6.002"}
                    """))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        Long id = db.queryForObject("SELECT id FROM t_plant_plant_activity WHERE pick_weight = 6.002", Long.class);

        assertThat(rowCount("t_plant_plant_activity")).isEqualTo(5);
        assertThat(db.queryForMap("SELECT pick_dest, plot_id, perf_percent, recorder_id, activity_date "
            + "FROM t_plant_plant_activity WHERE id = ?", id))
            .containsEntry("pick_dest", "sale").containsEntry("plot_id", null).containsEntry("perf_percent", 100)
            .containsEntry("recorder_id", 88L).containsEntry("activity_date", java.sql.Date.valueOf(TODAY));
        assertThat(db.queryForList("SELECT team_id FROM t_plant_activity_team WHERE activity_id = ? ORDER BY team_id",
            Long.class, id)).containsExactly(31L, 32L);
        assertThat(allocations()).containsExactly(new BigDecimal("3.001"), new BigDecimal("3.001"));
        assertThat(yields()).containsExactly(new BigDecimal("3.001"), new BigDecimal("3.001"), new BigDecimal("11.000"));
        assertThat(rowCount("t_warehouse_stock_flow")).isZero();
        assertThat(rowCount("t_warehouse_location_stock")).isZero();
        mvc.perform(get("/djs/warehouse/inout/veg/pick-activity/crops"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].saleWeight").value(14.002));
    }

    @Test
    void saleWithoutHarvestTeamsReachesNoWrite() {
        db.update("DELETE FROM t_plant_details_team");
        db.update("UPDATE t_plant_plant_details SET harvest_by = NULL");

        assertThatThrownBy(() -> workbench.submitActivitySale(new PickActivitySaleBo(10L, WEIGHT, null, null)))
            .isInstanceOf(ServiceException.class).hasMessage("该作物没有可用的采收班组，请先在采摘活动里配置");
        assertNoWrites();
    }

    @Test
    void activityPlotsNeedNoWarehouseSourceAndIntakeWritesOneFullWeightBasket() throws Exception {
        assertThat(workbench.plots(10L)).extracting(VegInPlotVo::plantDetailId).containsExactly(null, 91L, 92L, 93L);
        assertThat(workbench.plots(10L)).extracting(VegInPlotVo::harvestCompleted).containsExactly(true, false, false, true);
        assertThat(workbench.crops()).singleElement().satisfies(crop -> {
            assertThat(crop.getPendingPlotCount()).isEqualTo(4);
            assertThat(crop.getExpectedYield()).isEqualByComparingTo("400.000");
        });

        db.update("INSERT INTO t_plant_crop_info (id, crop_code, crop_name, predicted_per) VALUES (20, 'C20', '黄瓜', 100)");
        db.update("UPDATE t_plant_plant_details SET crop_id = 20, tenant_id = '1001' WHERE id = 97");
        mvc.perform(get("/djs/warehouse/inout/veg/in/crops"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2))
            .andExpect(jsonPath("$.data[1].cropId").value(20));
        mvc.perform(get("/djs/warehouse/inout/veg/in/plots").param("cropId", "20"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].kind").value("activity"))
            .andExpect(jsonPath("$.data[0].plantDetailId").value(97))
            .andExpect(jsonPath("$.data[0].plantingRecordId").doesNotExist());

        mvc.perform(post("/djs/warehouse/inout/veg/in/activity-submit").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"plantDetailId":"92","weight":"6.002","grossWeight":"7.002","tareWeight":"1.000",
                     "teamIds":["31"],"perfPercent":85}
                    """))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        Long id = db.queryForObject("SELECT id FROM t_plant_plant_activity", Long.class);
        assertThat(rowCount("t_plant_plant_activity")).isEqualTo(1);
        assertThat(db.queryForObject("SELECT plot_id FROM t_plant_plant_activity WHERE id = ?", Long.class, id)).isEqualTo(8L);
        assertThat(allocations()).containsExactly(WEIGHT);
        assertThat(db.queryForObject("SELECT plant_detail_id FROM t_plant_activity_allocation WHERE activity_id = ?", Long.class, id)).isEqualTo(92L);
        assertThat(yields()).containsExactly(new BigDecimal("0.000"), WEIGHT, new BigDecimal("11.000"));
        assertThat(db.queryForList("SELECT warehouse_id, flow_type, plot_id, change_quantity, gross_weight, tare_weight "
            + "FROM t_warehouse_stock_flow")).singleElement().satisfies(flow ->
            assertThat(flow).containsEntry("warehouse_id", 6L).containsEntry("flow_type", "veg_stock_in")
                .containsEntry("plot_id", 8L).containsEntry("change_quantity", WEIGHT)
                .containsEntry("gross_weight", new BigDecimal("7.002")).containsEntry("tare_weight", new BigDecimal("1.000")));
        assertThat(db.queryForList("SELECT plot_id, source_biz_id, product_stock FROM t_warehouse_location_stock"))
            .singleElement().satisfies(basket ->
                assertThat(basket).containsEntry("plot_id", 8L).containsEntry("source_biz_id", null).containsEntry("product_stock", WEIGHT));
        assertThat(rowCount("t_warehouse_handle_record")).isZero();
    }

    @Test
    void missingProductOrLocationAndStaleOrForeignDetailNeverLeavePartialWrites() {
        var wrongProduct = new VegInActivitySubmitBo(92L, 201L, WEIGHT, null, null, List.of(31L), 100);
        assertThatThrownBy(() -> workbench.submitActivityIn(wrongProduct)).hasMessageContaining("不在该作物的产品配置");
        assertNoWrites();
        when(cropProducts.primaryProductId(10L)).thenReturn(null);
        assertThatThrownBy(() -> workbench.submitActivityIn(activityIn(92L))).hasMessageContaining("未关联果蔬成品");
        assertNoWrites();
        when(cropProducts.primaryProductId(10L)).thenReturn(200L);
        when(products.selectById(200L)).thenReturn(null);
        assertThatThrownBy(() -> workbench.submitActivityIn(activityIn(92L))).hasMessageContaining("产品不存在");
        assertNoWrites();
        when(locations.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> workbench.submitActivityIn(activityIn(92L))).hasMessageContaining("L0006");
        assertNoWrites();

        // 旧明细与仍在采的明细共用同一个 plotId；仅校验 plotId 会错误放行。
        assertThatThrownBy(() -> workbench.submitActivityIn(activityIn(96L))).hasMessageContaining("已不可录入");
        assertThatThrownBy(() -> workbench.submitActivityIn(activityIn(97L))).hasMessageContaining("已不可录入");
        assertNoWrites();
    }

    @Test
    void ordinaryWeighAndZeroFinishKeepTheirSourceAndDoNotOverwriteOldActivityYield() {
        var submit = new VegInSubmitBo();
        submit.setPlantingRecordId(501L);
        submit.setWeight(new BigDecimal("4.125"));
        submit.setTeamIds(List.of(31L));
        submit.setPerfPercent(80);
        Long handle = workbench.submitIn(submit);
        var finish = new VegInFinishBo();
        finish.setPlantingRecordId(501L);
        assertThat(workbench.finishIn(finish)).isEqualTo(handle);

        assertThat(db.queryForList("SELECT record_weight FROM t_warehouse_handle_record ORDER BY record_weight", BigDecimal.class))
            .containsExactly(new BigDecimal("0.000"), new BigDecimal("4.125"));
        assertThat(db.queryForObject("SELECT source_biz_id FROM t_warehouse_location_stock", Long.class)).isEqualTo(501L);
        assertThat(rowCount("t_warehouse_stock_flow")).isEqualTo(1);
        assertThat(db.queryForObject("SELECT actual_yield FROM t_plant_plant_details WHERE id=95", BigDecimal.class))
            .isEqualByComparingTo("4.125");
        assertThat(db.queryForObject("SELECT actual_yield FROM t_plant_plant_details WHERE id=96", BigDecimal.class))
            .isEqualByComparingTo("19.000");
        assertThat(rowCount("t_plant_plant_activity")).isZero();

        submit.setPlantingRecordId(502L);
        finish.setPlantingRecordId(502L);
        assertThatThrownBy(() -> workbench.submitIn(submit)).hasMessageContaining("活动地块");
        assertThatThrownBy(() -> workbench.finishIn(finish)).hasMessageContaining("活动地块");
        assertThat(rowCount("t_warehouse_handle_record")).isEqualTo(2);
    }

    @Test
    void completedActivityIsClosedSeparatelyAndNeverReopensHistoricalSeason() throws Exception {
        var finish = new VegInFinishBo();
        finish.setPlantDetailId(91L);
        assertThatThrownBy(() -> workbench.finishIn(finish)).hasMessage("请先完成地块采收操作");
        finish.setPlantDetailId(96L);
        assertThatThrownBy(() -> workbench.finishIn(finish)).hasMessageContaining("已不可录入");
        finish.setPlantDetailId(94L);
        assertThatThrownBy(() -> workbench.finishIn(finish)).hasMessageContaining("已不可录入");
        assertThat(workbench.plots(10L)).filteredOn(p -> Long.valueOf(93L).equals(p.plantDetailId()))
            .singleElement().satisfies(p -> assertThat(p.harvestCompleted()).isTrue());

        finish.setPlantDetailId(93L);
        mvc.perform(post("/djs/warehouse/inout/veg/in/finish").contentType(MediaType.APPLICATION_JSON)
                .content("{\"plantDetailId\":\"93\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        assertThat(workbench.finishIn(finish)).isEqualTo(93L);
        assertThat(db.queryForObject("SELECT activity_in_finished_at IS NOT NULL FROM t_plant_plant_details WHERE id=93", Boolean.class)).isTrue();
        assertThat(db.queryForObject("SELECT harvest_status FROM t_plant_plant_details WHERE id=93", String.class)).isEqualTo("completed");
        assertThat(workbench.plots(10L)).noneMatch(p -> Long.valueOf(93L).equals(p.plantDetailId()));
        assertThatThrownBy(() -> workbench.submitActivityIn(activityIn(93L))).hasMessageContaining("已不可录入");
        assertNoWrites();
    }

    @Test
    void pickingOrdinaryPlotCanSwitchWithoutReclassifyingOldIntakeOrItsStock() {
        db.update("UPDATE t_plant_plant_details SET harvest_status='picking', end_harvestdate=NULL WHERE id=95");
        // 此测试同一地块上一茬活动已退茬，避免两个采摘中明细属于同一地块。
        db.update("UPDATE t_plant_plant_details SET rotated_at=NOW() WHERE id=92");
        var submit = new VegInSubmitBo();
        submit.setPlantingRecordId(501L);
        submit.setWeight(new BigDecimal("4.125"));
        submit.setTeamIds(List.of(31L));
        submit.setPerfPercent(80);
        workbench.submitIn(submit);
        var change = new PickToggleActivityBo();
        change.setId(95L);
        change.setIsPick(1);
        assertThat(pickPlan.toggleActivity(change)).isEqualTo(1);
        assertThat(db.queryForMap("SELECT harvest_status, is_pick, actual_yield, ordinary_yield_before_activity FROM t_plant_plant_details WHERE id=95"))
            .containsEntry("harvest_status", "picking").containsEntry("is_pick", 1)
            .containsEntry("actual_yield", new BigDecimal("4.125"))
            .containsEntry("ordinary_yield_before_activity", new BigDecimal("4.125"));
        change.setIsPick(2);
        assertThatThrownBy(() -> pickPlan.toggleActivity(change)).hasMessageContaining("不能取消采摘活动");
        assertThatThrownBy(() -> workbench.submitIn(submit)).hasMessageContaining("活动地块");
        assertThat(workbench.plots(10L)).noneMatch(p -> Long.valueOf(501L).equals(p.plantingRecordId()));
        assertThat(workbench.plots(10L)).anyMatch(p -> Long.valueOf(95L).equals(p.plantDetailId()));
        assertThat(warehouse.listPlotsByCrop(10L)).filteredOn(p -> Long.valueOf(501L).equals(p.getPlantingRecordId()))
            .singleElement().satisfies(p -> {
                assertThat(p.getHarvestWeight()).isEqualByComparingTo("4.125");
                assertThat(p.getWeighStatus()).isEqualTo("done");
            });
        workbench.submitActivityIn(activityIn(95L));
        assertThat(db.queryForObject("SELECT actual_yield FROM t_plant_plant_details WHERE id=95", BigDecimal.class)).isEqualByComparingTo("10.127");
        assertThat(db.queryForObject("SELECT ordinary_yield_before_activity FROM t_plant_plant_details WHERE id=95", BigDecimal.class)).isEqualByComparingTo("4.125");
        assertThat(db.queryForObject("SELECT SUM(product_stock) FROM t_warehouse_location_stock WHERE source_biz_id=501", BigDecimal.class)).isEqualByComparingTo("4.125");
        assertThat(db.queryForObject("SELECT SUM(product_stock) FROM t_warehouse_location_stock WHERE source_biz_id IS NULL", BigDecimal.class)).isEqualByComparingTo("6.002");
        var process = new ProcessSubmitBo();
        process.setPlantingRecordId(501L);
        process.setProcessWeight(BigDecimal.ZERO);
        process.setProcessFinish(1);
        process.setProcessUserId(88L);
        warehouse.submitProcess(process);
        assertThat(db.queryForObject("SELECT is_finish FROM t_warehouse_vegetable_handle WHERE planting_record_id=501", Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT SUM(product_stock) FROM t_warehouse_location_stock WHERE source_biz_id IS NULL", BigDecimal.class)).isEqualByComparingTo("6.002");
    }

    private static VegInActivitySubmitBo activityIn(Long detailId) {
        return new VegInActivitySubmitBo(detailId, null, WEIGHT, new BigDecimal("7.002"), BigDecimal.ONE, List.of(31L), 85);
    }

    private void assertNoWrites() {
        for (String table : List.of("t_plant_plant_activity", "t_plant_activity_allocation", "t_plant_activity_team",
            "t_warehouse_stock_flow", "t_warehouse_location_stock", "t_warehouse_handle_record")) {
            assertThat(rowCount(table)).as(table).isZero();
        }
        assertThat(yields()).containsExactly(new BigDecimal("0.000"), new BigDecimal("0.000"), new BigDecimal("11.000"));
    }

    private List<BigDecimal> allocations() {
        return db.queryForList("SELECT allocated_weight FROM t_plant_activity_allocation ORDER BY plant_detail_id", BigDecimal.class);
    }

    private List<BigDecimal> yields() {
        return db.queryForList("SELECT actual_yield FROM t_plant_plant_details WHERE id IN (91,92,93) ORDER BY id", BigDecimal.class);
    }

    private long rowCount(String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private void seed() {
        db.update("INSERT INTO t_plant_crop_info (id, crop_code, crop_name, predicted_per) VALUES (10, 'C10', '黄瓜', 100)");
        db.update("""
            INSERT INTO t_plant_plot_info (id, plot_code, plot_name, zone_id, plot_status, plot_area)
            VALUES (7, 'P07', 'P07', 1, 3, 1), (8, 'P08', 'P08', 1, 3, 1), (9, 'P09', 'P09', 1, 3, 1),
                   (11, 'P11', 'P11', 1, 3, 1), (12, 'P12', 'P12', 1, 3, 1)
            """);
        LocalDate since = TODAY.minusDays(7);
        LocalDate season = TODAY.minusDays(30);
        detail(91L, 7L, "picking", 1, season, since, null, 0, null);
        detail(92L, 8L, "picking", 1, season, since, null, 0, 31L);
        detail(93L, 9L, "completed", 1, season, since.minusDays(3), TODAY.minusDays(3), 11, 32L);
        detail(94L, 11L, "completed", 1, season, since, TODAY.minusDays(2), 13, 33L);
        db.update("UPDATE t_plant_plant_details SET rotated_at = NOW() WHERE id = 94");
        detail(95L, 8L, "completed", 2, TODAY.minusDays(20), since, TODAY, 0, 31L);
        detail(96L, 8L, "completed", 1, season.minusMonths(4), since.minusMonths(3), since.minusMonths(2), 19, 33L);
        detail(97L, 12L, "picking", 1, season, since, null, 0, 33L);
        db.update("UPDATE t_plant_plant_details SET tenant_id='1002' WHERE id=97");
        db.update("""
            INSERT INTO t_plant_work_team (id, team_name, team_status) VALUES
                   (31, '甲组', 1), (32, '乙组', 1), (33, '其他组', 1)
            """);
        db.update("""
            INSERT INTO t_plant_details_team (tenant_id, detail_id, team_id, role)
            VALUES ('1001', 91, 31, 'harvest'), ('1001', 91, 33, 'plant'), ('1002', 91, 33, 'harvest')
            """);
        db.update("""
            INSERT INTO t_warehouse_planting_record
                (id, plot_id, crop_id, crop_name, plant_date, harvest_date, harvest_weight, data_date)
            VALUES (501, 8, 10, '黄瓜', ?, ?, 0, NOW()), (502, 8, 10, '黄瓜', ?, ?, 0, NOW())
            """, TODAY.minusDays(20), TODAY, season.minusMonths(4), since.minusMonths(2));
    }

    private void detail(long id, long plotId, String status, int isPick, LocalDate planted, LocalDate start,
                        LocalDate end, int yield, Long team) {
        db.update("""
            INSERT INTO t_plant_plant_details (id, plant_id, plot_id, crop_id, plant_month, plant_period,
                begin_actualdate, begin_harvestdate, end_harvestdate, earliest_harvestdate, last_harvestdate,
                plant_status, harvest_status, plot_area, actual_yield, is_pick, harvest_by)
            VALUES (?, ?, ?, 10, 10, '05', ?, ?, ?, ?, ?, 'completed', ?, 1, ?, ?, ?)
            """, id, id, plotId, planted, start, end, start, TODAY, status, yield, isPick, team);
    }

    private void createTables() throws IOException {
        String initial = Files.readString(ROOT.resolve("script/sql/djs/init-fresh.sql"));
        for (String table : List.of("t_plant_crop_info", "t_plant_plant_activity", "t_plant_plant_details",
            "t_plant_plot_info", "t_plant_work_team", "t_plant_farm_records", "t_warehouse_stock_flow",
            "t_warehouse_planting_record", "t_warehouse_location_stock", "t_warehouse_location_info",
            "t_warehouse_product_info", "t_warehouse_vegetable_handle", "t_warehouse_handle_record")) {
            createTable(initial, table);
        }
        String teams = Files.readString(MIGRATIONS.resolve("V202608221300__G1-TEAMS-MULTISELECT-junction-tables.sql"));
        createTable(teams, "t_plant_details_team");
        createTable(teams, "t_plant_activity_team");
        createTable(Files.readString(MIGRATIONS.resolve("V202608221700__ROW64-handle-record-team-junction.sql")),
            "t_warehouse_handle_record_team");
        createTable(Files.readString(MIGRATIONS.resolve("V202608290100__V6-R16-R20-crop-product-config.sql")), "t_plant_crop_product");
        createTable(Files.readString(MIGRATIONS.resolve("V202610031100__PLT-V7-R118-pick-activity-allocation.sql")), "t_plant_activity_allocation");
        db.execute("ALTER TABLE t_plant_plant_activity ADD perf_percent INT NULL");
        db.execute("ALTER TABLE t_plant_plant_details ADD rotated_at DATETIME NULL, ADD pick_settle_round INT DEFAULT 0, "
            + "ADD transplant_adjusted TINYINT DEFAULT 0, ADD change_type VARCHAR(30)");
        db.execute(Files.readString(MIGRATIONS.resolve("V202610031540__PLT-V7-R137-R140-activity-intake.sql")));
        db.execute("ALTER TABLE t_warehouse_stock_flow ADD third_phase TINYINT DEFAULT 0, ADD crop_id BIGINT, "
            + "ADD harvest_batch_id BIGINT, ADD gross_weight DECIMAL(12,3), ADD tare_weight DECIMAL(12,3)");
        db.execute("ALTER TABLE t_warehouse_location_stock ADD source_biz_id BIGINT, ADD third_phase TINYINT DEFAULT 0");
        db.execute("ALTER TABLE t_warehouse_handle_record ADD product_id BIGINT, ADD team_id BIGINT, ADD perf_percent INT DEFAULT 100");
    }

    private void createTable(String sql, String table) {
        var statement = Pattern.compile("CREATE TABLE (?:IF NOT EXISTS )?`?" + table + "`?\\s*\\(.*?;(?=\\R|$)", Pattern.DOTALL)
            .matcher(sql);
        if (!statement.find()) {
            throw new IllegalStateException("Missing DDL for " + table);
        }
        db.execute(statement.group());
    }

    private static <T> T proxy(Class<T> type, T target, DataSourceTransactionManager tx) {
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(tx, new AnnotationTransactionAttributeSource()));
        return type.cast(proxy.getProxy());
    }
}
