package org.dromara.djs.common.security;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

@Tag("local")
@Tag("dev")
class ExpiredTokenLogoutInterceptorTest {

    private final ExpiredTokenLogoutInterceptor interceptor = new ExpiredTokenLogoutInterceptor();

    @Test
    void expiredTokenLogoutAnswersSuccessWithoutReachingController() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(false);
            assertFalse(interceptor.preHandle(new MockHttpServletRequest("POST", "/auth/logout"), response, new Object()));
        }
        assertEquals(200, response.getStatus());
        String body = response.getContentAsString();
        assertTrue(body.contains("\"code\":200"), body);
        assertTrue(body.contains("退出成功"), body);
    }

    @Test
    void validTokenLogoutGoesThroughNormally() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            assertTrue(interceptor.preHandle(new MockHttpServletRequest("POST", "/auth/logout"), response, new Object()));
        }
        assertEquals("", response.getContentAsString());
    }
}
