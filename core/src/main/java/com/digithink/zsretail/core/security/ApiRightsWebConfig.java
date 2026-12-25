package com.digithink.zsretail.core.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 3.12.0: {@link ApiRightsGuard} in front of every address, before the other checks (the POS machine's). */
@Configuration
public class ApiRightsWebConfig implements WebMvcConfigurer {

	private final ApiRightsGuard guard;

	public ApiRightsWebConfig(ApiRightsGuard guard) {
		this.guard = guard;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(guard).order(Ordered.HIGHEST_PRECEDENCE);
	}
}
