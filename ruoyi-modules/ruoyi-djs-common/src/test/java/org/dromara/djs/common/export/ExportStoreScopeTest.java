package org.dromara.djs.common.export;

import org.dromara.djs.common.store.domain.Store;
import org.dromara.djs.common.store.mapper.StoreMapper;
import org.dromara.djs.common.store.service.IStoreUserRelationService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("dev")
class ExportStoreScopeTest {

    private static Store store(long id) {
        Store store = new Store();
        store.setId(id);
        store.setStoreName("店" + id);
        return store;
    }

    private static ExportStoreScope scope(List<Long> accessible) {
        StoreMapper stores = mock(StoreMapper.class);
        when(stores.selectList(any())).thenReturn(List.of(store(1), store(2), store(3)));
        IStoreUserRelationService relation = mock(IStoreUserRelationService.class);
        when(relation.currentAccessibleStoreIds()).thenReturn(accessible);
        return new ExportStoreScope(stores, relation);
    }

    @Test
    void unrestrictedScopeHonoursSelection() {
        assertThat(scope(null).visibleStores(List.of())).extracting(Store::getId).containsExactly(1L, 2L, 3L);
        assertThat(scope(null).visibleStores(List.of(2L))).extracting(Store::getId).containsExactly(2L);
    }

    @Test
    void wallLimitsToBoundStoresEvenWhenOthersAreRequested() {
        assertThat(scope(List.of(2L)).visibleStores(List.of())).extracting(Store::getId).containsExactly(2L);
        assertThat(scope(List.of(2L)).visibleStores(List.of(1L, 3L))).isEmpty();
        assertThat(scope(List.of()).visibleStores(List.of())).as("开墙无绑定 = 一家都看不到").isEmpty();
    }
}
