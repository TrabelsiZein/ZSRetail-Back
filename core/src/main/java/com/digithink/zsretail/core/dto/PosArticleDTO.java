package com.digithink.zsretail.core.dto;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSubFamily;

import lombok.Data;

/**
 * 3.13.0 (POS_GROUP_VARIANTS): one tile of the POS for an article (an ERP item number) with several variants to sell; made by
 * {@code PosArticles}. It is not an item and carries no item id nor barcode, so nothing can put it in a cart: a click asks its
 * variants (GET /item/pos/variants). An article with one variant to sell travels as that item, as without the setting.
 */
@Data
public class PosArticleDTO {

	/** The ERP item number its variants share; always set, and what tells this tile from an item. */
	private String articleNo;

	private String name;

	/** How many of its variants the POS sells, 2 or more. */
	private int variantCount;

	/** The cheapest variant, before VAT with its VAT, as an item's: the tile's price, or its "from" price. */
	private Double unitPrice;
	private Integer defaultVAT;

	/** Its variants do not all have the same price with VAT: the tile says "from". */
	private boolean priceVaries;

	/** The clearance of the article, only when all its variants have the same one (the struck public price of an item's tile). */
	private Boolean clearance;
	private Double publicPrice;

	/** The picture: the first variant that has one; imageUrl as an item's, imageItemId the variant it belongs to. */
	private String imageUrl;
	private Long imageItemId;

	/** Where it lives, as an item's (the search's subtitle). */
	private ItemFamily itemFamily;
	private ItemSubFamily itemSubFamily;
}
