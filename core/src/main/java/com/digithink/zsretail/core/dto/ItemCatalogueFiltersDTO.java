package com.digithink.zsretail.core.dto;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Fiches items (3.1.0): what the head office page "Fiches items" shows, from the customer's data (no configuration):
 * the flags its columns, filters and labels follow, and the choices of its filters. Read once when the page opens.
 */
@Data
@NoArgsConstructor
public class ItemCatalogueFiltersDTO {

	/** A NAV item number has 2 items or more. */
	private boolean hasVariants;

	/** An item has a family. */
	private boolean hasFamilies;

	/** An item has a division. */
	private boolean hasDivision;

	/** An item has a catégorie. */
	private boolean hasCategory;

	/** An item has a section. */
	private boolean hasSection;

	/** The points de stock (active or not); head office only (0 on a store). */
	private long stockPointCount;

	/** A barcode exists. */
	private boolean hasBarcodes;

	/** The families that have an item, by name, with their catégorie (parentCode, null without one). */
	private List<Option> families = new ArrayList<>();

	/** The sub-families that have an item, by name, with their family (parentId). */
	private List<Option> subFamilies = new ArrayList<>();

	/** The division codes of the items (code only: no table). */
	private List<Option> divisions = new ArrayList<>();

	private List<Option> categories = new ArrayList<>();

	/** The section codes of the items, with their sub-family's code (parentCode, null when the table has no row). */
	private List<Option> sections = new ArrayList<>();

	/** The points de stock in list order; head office only (empty on a store). */
	private List<Option> stockPoints = new ArrayList<>();

	/** 3.12.0 (ZEN), a store only: true when its head office sent it discounts per item (the column, the filter, the card's tab). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean withItemDiscounts;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Option {

		/** The row's id; null for a code (division, catégorie, section). */
		private Long id;

		private String code;

		private String name;

		/** A sub-family's family id; null otherwise. */
		private Long parentId;

		/**
		 * Classification column (3.1.0): a family's catégorie code, a section's sub-family code (the page's filters
		 * narrow the level below by it); null otherwise.
		 */
		private String parentCode;
	}
}
