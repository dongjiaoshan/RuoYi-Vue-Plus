package org.dromara.djs.plant.activity.service;

import org.dromara.djs.plant.activity.domain.PlantActivity;
import org.dromara.djs.plant.activity.domain.bo.PickActivityRecordBo;

import java.time.LocalDate;
import java.util.List;

public interface IPlantActivityService {

    /** 写原始活动、班组和地块分摊，加入调用方的入库事务。 */
    Long recordPickActivity(PickActivityRecordBo bo);

    List<PickPlot> listPickPlots(Long cropId);

    /** 采摘完成后收口活动地块的仓库入库，不改变采摘产量、库存或农事记录。 */
    Long finishActivityIntake(Long detailId);

    record PickPlot(Long detailId, Long plotId, String plotCode) {
    }

    /**
     * 采摘活动记录列表（mp 采摘活动记录，按采摘日期倒序）。
     *
     * @param cropId 作物 id（可空 = 全场查询，不按作物过滤；非空则按作物过滤）
     * @param begin  起始采摘日期（含，可空 = 不限下界）
     * @param end    结束采摘日期（含，可空 = 不限上界）
     * @return 采摘活动流水列表（无数据返空列表，按 {@code activity_date} 倒序）
     */
    List<PlantActivity> listRecords(Long cropId, LocalDate begin, LocalDate end);
}
