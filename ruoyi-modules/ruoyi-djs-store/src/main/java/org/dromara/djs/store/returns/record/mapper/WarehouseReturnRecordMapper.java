package org.dromara.djs.store.returns.record.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.dromara.djs.store.returns.record.domain.query.ReturnRecordQuery;
import org.dromara.djs.store.returns.record.domain.vo.ReturnRecordVo;

import java.util.List;

@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface WarehouseReturnRecordMapper {
    IPage<ReturnRecordVo> selectList(IPage<ReturnRecordVo> page, @Param("tenantId") String tenantId,
                                     @Param("query") ReturnRecordQuery query);

    List<ReturnRecordVo> selectExport(@Param("tenantId") String tenantId, @Param("query") ReturnRecordQuery query);
}
