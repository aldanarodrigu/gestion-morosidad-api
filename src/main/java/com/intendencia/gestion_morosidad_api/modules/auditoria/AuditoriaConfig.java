package com.intendencia.gestion_morosidad_api.modules.auditoria;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class AuditoriaConfig {
    @Bean
    FilterRegistrationBean<AuditoriaHttpFilter> auditoriaHttp(JdbcTemplate jdbc, JsonMapper json) {
        var registro = new FilterRegistrationBean<>(new AuditoriaHttpFilter(jdbc, json));
        registro.addUrlPatterns("/api/*");
        // Spring Security ejecuta su filtro antes (orden -100) y mantiene disponible el usuario.
        registro.setOrder(0);
        return registro;
    }
}
