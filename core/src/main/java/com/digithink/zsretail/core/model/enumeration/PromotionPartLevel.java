package com.digithink.zsretail.core.model.enumeration;

/**
 * 3.12.0, the linked offers: the level of one row of a part, and what its code is: an article (ITEM: Item.itemCode), every
 * variant of an ERP item number (NAV_ITEM), a famille, a sous-famille, a section, a catégorie or a division (their business
 * codes, as the items carry them). A list of articles is several rows. The constant name is what the database stores
 * (promotion_part.target_level).
 */
public enum PromotionPartLevel {
	ITEM, NAV_ITEM, ITEM_FAMILY, ITEM_SUBFAMILY, SECTION, CATEGORY, DIVISION
}
