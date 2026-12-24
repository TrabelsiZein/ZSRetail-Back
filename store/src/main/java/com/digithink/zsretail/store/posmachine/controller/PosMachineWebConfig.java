package com.digithink.zsretail.store.posmachine.controller;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 3.2.0, POS machines step 2, part B: the selling guard (rule 3) in front of the sales and returns endpoints of the store
 * application, and of the exchange since 3.9.0 (never a head office: a store class). The guard itself picks the methods it restricts.
 */
@Configuration
public class PosMachineWebConfig implements WebMvcConfigurer {

	private final PosMachineSellingGuard guard;
	/** 3.12.0: a sale, a hold or an update of a POS page below the minimum number is refused. */
	private final PosPageGuard page;

	public PosMachineWebConfig(PosMachineSellingGuard guard, PosPageGuard page) {
		this.guard = guard;
		this.page = page;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(guard).addPathPatterns("/sales-header/**", "/return-header/**", "/cash-movement/**", "/exchange/**");
		registry.addInterceptor(page).addPathPatterns("/sales-header/**", "/exchange/**");
	}
}
