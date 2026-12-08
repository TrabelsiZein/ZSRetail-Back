package com.digithink.zsretail.connector.zen.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z2): a row of the page customers of the API (the store's account): its number, its name,
 * its block ("_x0020_", Business Central's blank option, when not blocked; Ship, Invoice, All) and when Business
 * Central last changed it. The address fields are not read.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenCustomerRow {

	private String number;
	@JsonAlias("displayName")
	private String name;
	private String blocked;
	private String lastModifiedDateTime;
}
