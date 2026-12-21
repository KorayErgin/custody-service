package studio.custody.core;

import jakarta.servlet.http.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;
import studio.custody.security.Actor;

/** A local block also applies to reads. Writes recheck after taking the platform lock. */
@Configuration(proxyBeanMethods=false)
class ClientAccess implements WebMvcConfigurer, HandlerInterceptor {
    private final JdbcTemplate db;
    ClientAccess(JdbcTemplate db){this.db=db;}
    @Override public void addInterceptors(InterceptorRegistry registry){
        registry.addInterceptor(this).addPathPatterns("/v1/**");
    }
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler){
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth!=null && auth.getPrincipal() instanceof Actor a)ControlService.client(db,a);
        return true;
    }
}
