package com.digithink.zsretail.store.holink.controller;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.holink.service.PaymentMethodsDownHandler;

/**
 * 3.12.0 (ZEN): GET /payment-method/head-office-state, on a store whose payment methods are the head office's only: whether it has
 * the head office's list ({@link PaymentMethodsDownHandler#state}); a logged user, as the methods themselves.
 */
@RestController
@RequestMapping("payment-method")
@ConditionalOnInstallation(Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE)
public class PaymentMethodStateAPI {

	private final PaymentMethodsDownHandler handler;

	public PaymentMethodStateAPI(PaymentMethodsDownHandler handler) {
		this.handler = handler;
	}

	@GetMapping("/head-office-state")
	public Map<String, Object> state() {
		return handler.state();
	}
}
