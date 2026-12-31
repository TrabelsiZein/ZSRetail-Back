package com.digithink.zsretail.core.link.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): one record of the copies down STORE_SETTINGS, a setting of the head office for its stores; 3.13.0: of
 * COMPANY_INFO too, a field of the company information (the logo's value is its image); 3.14.0: of STORE_JOBS, an order for an ERP job.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class StoreSettingDTO {

	/** The general_setup code, the CompanyField code, or the one of an ERP job's value (StoreJobOrder). */
	private String code;
	private String value;
	/** Raised by each change and each "send again" of this setting: a store applies a number once.
	 * STORE_JOBS: the time of the order, in milliseconds (a store refuses one made before its database). */
	private long revision;
}
