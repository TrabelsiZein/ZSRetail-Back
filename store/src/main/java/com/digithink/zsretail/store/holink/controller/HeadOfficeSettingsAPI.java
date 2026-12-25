package com.digithink.zsretail.store.holink.controller;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.holink.service.StoreSettingsDownHandler;

/**
 * 3.12.0 (ZEN): GET /general-setup/head-office-values, on a store linked to a head office: {code: value}, the last value received of
 * each setting ({@link StoreSettingsDownHandler#lastReceived}), {} when the head office sends none; a logged user, as the settings
 * themselves.
 */
@RestController
@RequestMapping("general-setup")
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class HeadOfficeSettingsAPI {

	private final StoreSettingsDownHandler handler;

	public HeadOfficeSettingsAPI(StoreSettingsDownHandler handler) {
		this.handler = handler;
	}

	@GetMapping("/head-office-values")
	public Map<String, String> values() {
		return handler.lastReceived();
	}
}
