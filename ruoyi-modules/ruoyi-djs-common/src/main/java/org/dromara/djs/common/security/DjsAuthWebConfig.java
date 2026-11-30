package org.dromara.djs.common.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 登录相关的 djs 侧 Web 扩展（不改 ruoyi-admin 的 AuthController / SysLoginService）。
 */
@Configuration
public class DjsAuthWebConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new ExpiredTokenLogoutInterceptor())
            .addPathPatterns(ExpiredTokenLogoutInterceptor.LOGOUT_PATH);
    }
}
