package com.digithink.zsretail.store.holink.controller;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.holink.service.CompanyInfoDownHandler;

/**
 * 3.13.0: GET /company-info/head-office-values, on a store linked to a head office, for its Company Information page: {code: value},
 * the last value received of each field that is not the store's now (the logo: its mark, "" for no logo); {} when the head office
 * sends none. A logged user, unlike GET /company-info.
 */
@RestController
@RequestMapping("company-info")
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class HeadOfficeCompanyInfoAPI {

	private final CompanyInfoDownHandler handler;

	public HeadOfficeCompanyInfoAPI(CompanyInfoDownHandler handler) {
		this.handler = handler;
	}

	@GetMapping("/head-office-values")
	public Map<String, String> values() {
		return handler.different();
	}
}
