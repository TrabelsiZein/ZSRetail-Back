package com.digithink.zsretail.connector.zen.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z2): a row of the page locations of the API, a store marked "magasin ZS Retail" in
 * Business Central: its code, its name, its customer (customerNo, "Client ZS Retail du magasin": the account of the
 * store's tickets) and when Business Central last changed it. The address fields are not read.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenLocationRow {

	public static final String FIELDS = "code,name,customerNo,lastModifiedDateTime";

	private String code;
	private String name;
	private String customerNo;
	/** ISO with its offset; 0001-01-01T00:00:00Z when Business Central has none. */
	private String lastModifiedDateTime;
}
