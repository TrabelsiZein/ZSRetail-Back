package com.digithink.zsretail.core.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.10.0 (ZEN): the optional filters of the target lookup's items (GET /item/lookup, scope ITEM), each a code; blank or
 * absent = no filter. Several together: an item must meet them all. The levels are read as a promotion reads them:
 * catégorie = the item's own, else its famille's (PromotionCalculationService.categoryCodeOf).
 */
@Data
@NoArgsConstructor
public class ItemLookupFilterDTO {

	private String category;
	private String family;
	private String subFamily;
	private String section;
	private String division;
}
