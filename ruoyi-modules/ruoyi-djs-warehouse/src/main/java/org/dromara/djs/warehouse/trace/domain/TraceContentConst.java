package org.dromara.djs.warehouse.trace.domain;

/**
 * 追溯事件类型常量（TRC-CORE-001），对齐字典 {@code djs_trace_content} + DDL
 * {@code t_warehouse_trace_event.trace_content VARCHAR(32)}。
 *
 * <p>V1 7 种事件（doc/11 §4.2 + DDL 实证）：各工序完成时 hook 调
 * {@link org.dromara.djs.warehouse.trace.service.ITraceService#recordEvent} 写入。
 * 用常量代替散字符串字面量，避免 hook 点拼错。</p>
 *
 * @author djs
 * @since TRC-CORE-001
 */
public final class TraceContentConst {

    /** 出栏上市（出栏工序）。 */
    public static final String MARKETING = "marketing";

    /** 燎毛（燎毛工序）。 */
    public static final String SINGE = "singe";

    /** 屠宰分割（分割工序）。 */
    public static final String SLAUGHTER = "slaughter";

    /** 排酸（分割排酸工序）。 */
    public static final String ACID = "acid";

    /** 入库（打包入库工序）。 */
    public static final String IN_STOCK = "in_stock";

    /** 白条入库（燎毛处理完成、白条称重入库时刻；邓博 row19 拆出的独立事件）。 */
    public static final String WHITE_BAR_IN = "white_bar_in";

    /** 白条出库（领用）（白条被领用出库进入分割时刻；邓博 row19 拆出的独立事件）。 */
    public static final String WHITE_BAR_PICK = "white_bar_pick";

    /**
     * 白条分割（白条在分割管理中首次分割时刻；邓博 row61 猪肉追溯时间轴节点）。
     * 非 trace_event 落地：追溯聚合时按 {@code t_warehouse_pig_cut_record.cut_start_time}
     * （out_type='cut' 最早一次）合成，与果蔬合成工序节点同范式。
     */
    public static final String WHITE_BAR_CUT = "white_bar_cut";

    /** 发货（发货确认工序）。 */
    public static final String SHIP = "ship";

    /** 到店（门店签收工序）。 */
    public static final String ARRIVAL = "arrival";

    // ===== 果蔬链合成工序节点（非 trace_event 落地，veg 聚合时按上游业务表时间补造，见 fillVeg）=====

    /** 种植（果蔬链：非移栽作物）。 */
    public static final String SOWING = "sowing";

    /** 播种（果蔬链：移栽作物）。 */
    public static final String SEED_SOW = "seed_sow";

    /** 移栽（果蔬链：移栽或育苗挪苗落地）。 */
    public static final String TRANSPLANTING = "transplanting";

    /** 采摘（果蔬链：采摘起始；字典 label「采摘」，邓博 row19）。 */
    public static final String HARVEST = "harvest";

    /** 毛菜处理（果蔬链：毛菜处理工序）。 */
    public static final String VEG_HANDLE = "veg_handle";

    /** 打包（果蔬链：成品打包工序）。 */
    public static final String PACK = "pack";

    private TraceContentConst() {
    }
}
