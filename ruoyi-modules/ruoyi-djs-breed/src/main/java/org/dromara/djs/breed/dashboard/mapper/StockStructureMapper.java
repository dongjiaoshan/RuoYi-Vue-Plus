package org.dromara.djs.breed.dashboard.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * 养殖日末存栏结构（表 {@code t_farm_stock_structure_daily}）的取数与落盘。
 *
 * <p>取数全部读当日收盘快照 {@code t_farm_pig_snapshot}，与期末存栏同源；SQL 显式限定租户。</p>
 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface StockStructureMapper {

    /** 当日收盘快照行数；0 表示该日没有快照（上线前），不写存栏结构。 */
    @Select("SELECT COUNT(*) FROM t_farm_pig_snapshot WHERE tenant_id = #{tenantId} AND snap_date = #{day}")
    int snapshotSize(@Param("tenantId") String tenantId, @Param("day") LocalDate day);

    /** 当日全部在场母猪按收盘状态计数。 */
    @Select("""
        SELECT current_status AS code, COUNT(*) AS headCount
          FROM t_farm_pig_snapshot
         WHERE tenant_id = #{tenantId} AND snap_date = #{day} AND pig_type = 'sow'
         GROUP BY current_status
        """)
    List<CodeCount> sowStatusCounts(@Param("tenantId") String tenantId, @Param("day") LocalDate day);

    /**
     * 当日生产母猪（非后备、非终止、状态非空）按当日胎次计数。
     * 当日胎次 = 猪档现胎次 − 统计日之后的有效分娩次数，不低于 0。
     */
    @Select("""
        SELECT GREATEST(COALESCE(p.parity, 0) - (
                   SELECT COUNT(*) FROM t_farm_pig_farrow f
                    WHERE f.tenant_id = s.tenant_id AND f.pig_id = s.pig_id AND f.del_flag = '0'
                      AND f.farrow_date >= DATE_ADD(#{day}, INTERVAL 1 DAY)), 0) AS parity,
               COUNT(*) AS headCount
          FROM t_farm_pig_snapshot s
          JOIN t_farm_pig_info p ON p.tenant_id = s.tenant_id AND p.id = s.pig_id
         WHERE s.tenant_id = #{tenantId} AND s.snap_date = #{day} AND s.pig_type = 'sow'
           AND s.current_status NOT IN ('', 'HB', 'END')
         GROUP BY 1
        """)
    List<ParityCount> parityCounts(@Param("tenantId") String tenantId, @Param("day") LocalDate day);

    /** 当日配种态（PZ）母猪距最近一次有效配种的天数；无配种记录时天数为 NULL。 */
    @Select("""
        SELECT DATEDIFF(#{day}, (
                   SELECT MAX(DATE(b.breeding_date)) FROM t_farm_pig_breeding b
                    WHERE b.tenant_id = s.tenant_id AND b.pig_id = s.pig_id AND b.del_flag = '0'
                      AND b.breeding_date < DATE_ADD(#{day}, INTERVAL 1 DAY))) AS days,
               COUNT(*) AS headCount
          FROM t_farm_pig_snapshot s
         WHERE s.tenant_id = #{tenantId} AND s.snap_date = #{day}
           AND s.pig_type = 'sow' AND s.current_status = 'PZ'
         GROUP BY 1
        """)
    List<DaysCount> pregnancyDayCounts(@Param("tenantId") String tenantId, @Param("day") LocalDate day);

    /** 当日后备状态（HB）母猪按出生日期计数（与小程序库存分布的后备同一批猪，D-0239）。 */
    @Select("""
        SELECT birth_date AS birthDate, COUNT(*) AS headCount
          FROM t_farm_pig_snapshot
         WHERE tenant_id = #{tenantId} AND snap_date = #{day} AND pig_type = 'sow' AND current_status = 'HB'
         GROUP BY birth_date
        """)
    List<BirthCount> reserveBirthCounts(@Param("tenantId") String tenantId, @Param("day") LocalDate day);

    @Delete("DELETE FROM t_farm_stock_structure_daily WHERE tenant_id = #{tenantId} AND stat_date = #{day}")
    int deleteDay(@Param("tenantId") String tenantId, @Param("day") LocalDate day);

    @Insert("""
        <script>
        INSERT INTO t_farm_stock_structure_daily (tenant_id, stat_date, dimension, bucket, head_count, create_time)
        VALUES
        <foreach collection="rows" item="r" separator=",">
          (#{tenantId}, #{day}, #{r.dimension}, #{r.bucket}, #{r.headCount}, NOW())
        </foreach>
        </script>
        """)
    int insertDay(@Param("tenantId") String tenantId, @Param("day") LocalDate day, @Param("rows") List<StructureRow> rows);

    /** 区间内逐日逐档头数，按日期、维度排序。 */
    @Select("""
        SELECT stat_date AS statDate, dimension, bucket, head_count AS headCount
          FROM t_farm_stock_structure_daily
         WHERE tenant_id = #{tenantId} AND stat_date BETWEEN #{from} AND #{to} AND del_flag = '0'
         ORDER BY stat_date, dimension
        """)
    List<StructureDayRow> selectRange(@Param("tenantId") String tenantId, @Param("from") LocalDate from,
                                      @Param("to") LocalDate to);

    /** 逐日统计在养育肥猪在月末和未来四个周界达到 366 日龄的累计头数。 */
    @Select("""
        SELECT snap_date AS statDate,
               COUNT(CASE WHEN DATEDIFF(LAST_DAY(snap_date), birthDate) > 365 THEN 1 END) AS monthEnd,
               COUNT(CASE WHEN DATEDIFF(DATE_ADD(snap_date, INTERVAL 7 DAY), birthDate) > 365 THEN 1 END) AS throughWeek1,
               COUNT(CASE WHEN DATEDIFF(DATE_ADD(snap_date, INTERVAL 14 DAY), birthDate) > 365 THEN 1 END) AS throughWeek2,
               COUNT(CASE WHEN DATEDIFF(DATE_ADD(snap_date, INTERVAL 21 DAY), birthDate) > 365 THEN 1 END) AS throughWeek3,
               COUNT(CASE WHEN DATEDIFF(DATE_ADD(snap_date, INTERVAL 28 DAY), birthDate) > 365 THEN 1 END) AS throughWeek4
        FROM (
            SELECT snap_date, CASE WHEN pig_type = 'fattening' AND current_status <> 'END' THEN birth_date END AS birthDate
            FROM t_farm_pig_snapshot
            WHERE tenant_id = #{tenantId} AND snap_date BETWEEN #{from} AND #{to}
        ) snapshot
        GROUP BY snap_date
        """)
    List<FatteningAgeCounts> selectFatteningAgeCounts(@Param("tenantId") String tenantId,
                                                      @Param("from") LocalDate from, @Param("to") LocalDate to);

    record FatteningAgeCounts(LocalDate statDate, int monthEnd, int throughWeek1, int throughWeek2,
                              int throughWeek3, int throughWeek4) {}

    record CodeCount(String code, int headCount) {}

    record ParityCount(int parity, int headCount) {}

    record DaysCount(Integer days, int headCount) {}

    record BirthCount(LocalDate birthDate, int headCount) {}

    record StructureRow(String dimension, String bucket, int headCount) {}

    record StructureDayRow(LocalDate statDate, String dimension, String bucket, int headCount) {}
}
