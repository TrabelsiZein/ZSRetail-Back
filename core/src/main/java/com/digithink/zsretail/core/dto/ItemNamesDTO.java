package com.digithink.zsretail.core.dto;

import java.util.ArrayList;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0, POST /item/names: the names of articles by their codes and of ERP item numbers (the articles of an offer, which
 * keeps codes only). Each code as the article has it; one that no article has is not in the answer.
 */
@Data
@NoArgsConstructor
public class ItemNamesDTO {

	private List<ItemName> items = new ArrayList<>();
	private List<NavItemName> navItems = new ArrayList<>();

	@Data
	@AllArgsConstructor
	public static class ItemName {
		private Long id;
		private String code;
		private String name;
	}

	/** name: the first in alphabetical order when the number's variants have several, as in the promotions list. */
	@Data
	@AllArgsConstructor
	public static class NavItemName {
		private String navItemNo;
		private String name;
	}

	/** The body; an absent list reads nothing. */
	@Data
	@NoArgsConstructor
	public static class Request {
		private List<String> itemCodes;
		private List<String> navItemNos;
	}
}
