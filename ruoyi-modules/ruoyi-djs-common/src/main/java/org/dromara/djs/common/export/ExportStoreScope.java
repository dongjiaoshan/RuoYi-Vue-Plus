package org.dromara.djs.common.export;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.dromara.djs.common.store.domain.Store;
import org.dromara.djs.common.store.mapper.StoreMapper;
import org.dromara.djs.common.store.service.IStoreUserRelationService;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 导出可见的门店：按当前登录人的门店数据范围（关墙、超管、租管不限制；开墙只看已绑定门店），再按所选门店筛选。
 *
 * <p>导出接口不在门店业务域路由下，门店上下文拦截器不会写入范围，所以这里直接取当前登录人的范围，
 * 不依赖请求头里的当前门店。</p>
 */
@Component
@RequiredArgsConstructor
public class ExportStoreScope {

    private final StoreMapper storeMapper;
    private final IStoreUserRelationService storeUserRelationService;

    public List<Store> visibleStores(List<Long> requested) {
        List<Long> accessible = storeUserRelationService.currentAccessibleStoreIds();
        return storeMapper.selectList(new LambdaQueryWrapper<Store>().orderByAsc(Store::getId)).stream()
            .filter(store -> accessible == null || accessible.contains(store.getId()))
            .filter(store -> requested == null || requested.isEmpty() || requested.contains(store.getId()))
            .toList();
    }
}
