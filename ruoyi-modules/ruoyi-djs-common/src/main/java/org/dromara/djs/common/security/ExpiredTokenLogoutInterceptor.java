package org.dromara.djs.common.security;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.core.domain.R;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

/**
 * 退出接口遇到已失效的 token 直接答「退出成功」。
 *
 * <p>ruoyi 的 {@code SysLoginService.logout} 本意是忽略未登录，但 token 失效（如网页端登录满 30 天）时
 * sa-token 取 Token-Session 抛的是 {@code SaTokenException}，不在它的 catch 里，退出接口返回 500
 * 「发生未知异常」。前端要等退出成功才清本地 token，于是设备卡在报错 / 白屏，进不了登录页。
 * token 已失效即服务端没有会话可清，答成功让前端清本地、跳登录页；token 有效时放行，照常走原退出逻辑。</p>
 */
public class ExpiredTokenLogoutInterceptor implements HandlerInterceptor {

    public static final String LOGOUT_PATH = "/auth/logout";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!"POST".equalsIgnoreCase(request.getMethod()) || StpUtil.isLogin()) {
            return true;
        }
        response.setStatus(HttpServletResponse.SC_OK);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(MAPPER.writeValueAsString(R.ok("退出成功")));
        return false;
    }
}
