package com.digithink.zsretail.core.link.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): one record of the copies down STORE_SETTINGS, a setting of the head office for its stores; 3.13.0: of
 * COMPANY_INFO too, a field of the company information (the logo's value is its image).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class StoreSettingDTO {

	/** The general_setup code, or the CompanyField code. */
	private String code;
	private String value;
	/** Raised by each change and each "send again" of this setting: a store applies a number once. */
	private long revision;
}
