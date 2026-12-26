package com.digithink.zsretail.core.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import com.digithink.zsretail.core.dto.PosArticleDTO;
import com.digithink.zsretail.core.model.Item;

/**
 * 3.13.0, "Regrouper les variantes dans l'écran de caisse": the items of a POS list as one tile per article. The one place of
 * the rule (docs/modules/pos-variants.md): an article is an ERP item number (item.nav_item_no); an item without one is a tile
 * of its own, unchanged; an article with one item in the list is that item, unchanged; one with several is a
 * {@link PosArticleDTO}. The tiles are in the order of the list: an article where its first item is. The lists hold only
 * what the POS sells ({@link ItemService#listedInPos}), so an inactive, hidden or unpriced variant is never counted.
 */
public final class PosArticles {

	private PosArticles() {
	}

	/** The article of an item as SQL Server compares it (trimmed, whatever the case); null for an item without one. */
	static String articleKey(String navItemNo) {
		String number = navItemNo == null ? "" : navItemNo.trim();
		return number.isEmpty() ? null : number.toUpperCase(Locale.ROOT);
	}

	/** Items and {@link PosArticleDTO}, their pictures already as the tiles show them (ItemMainImages.forTiles). */
	public static List<Object> tiles(List<Item> items) {
		Map<String, List<Item>> articles = new HashMap<>();
		List<List<Item>> inOrder = new ArrayList<>();
		for (Item item : items) {
			String article = articleKey(item.getNavItemNo());
			List<Item> variants = article == null ? null : articles.get(article);
			if (variants == null) {
				variants = new ArrayList<>(1);
				inOrder.add(variants);
				if (article != null) {
					articles.put(article, variants);
				}
			}
			variants.add(item);
		}
		List<Object> tiles = new ArrayList<>(inOrder.size());
		inOrder.forEach(variants -> tiles.add(variants.size() == 1 ? variants.get(0) : tile(variants)));
		return tiles;
	}

	private static PosArticleDTO tile(List<Item> variants) {
		Item first = variants.get(0);
		Item cheapest = first;
		boolean priceVaries = false;
		boolean sameClearance = true;
		Item pictured = null;
		for (Item variant : variants) {
			priceVaries |= priceWithVat(variant) != priceWithVat(first);
			sameClearance &= Boolean.TRUE.equals(variant.getClearance()) == Boolean.TRUE.equals(first.getClearance())
					&& Objects.equals(variant.getPublicPrice(), first.getPublicPrice());
			if (priceWithVat(variant) < priceWithVat(cheapest)) {
				cheapest = variant;
			}
			if (pictured == null && variant.getImageUrl() != null && !variant.getImageUrl().trim().isEmpty()) {
				pictured = variant;
			}
		}
		PosArticleDTO tile = new PosArticleDTO();
		tile.setArticleNo(first.getNavItemNo().trim());
		tile.setName(first.getName());
		tile.setVariantCount(variants.size());
		tile.setUnitPrice(cheapest.getUnitPrice());
		tile.setDefaultVAT(cheapest.getDefaultVAT());
		tile.setPriceVaries(priceVaries);
		if (sameClearance && !priceVaries) {
			tile.setClearance(first.getClearance());
			tile.setPublicPrice(first.getPublicPrice());
		}
		if (pictured != null) {
			tile.setImageUrl(pictured.getImageUrl());
			tile.setImageItemId(pictured.getId());
		}
		tile.setItemFamily(first.getItemFamily());
		tile.setItemSubFamily(first.getItemSubFamily());
		return tile;
	}

	/** The price the tile shows, in millimes: two prices are the same when the cashier reads the same amount. */
	private static long priceWithVat(Item item) {
		double vat = item.getDefaultVAT() == null ? 0 : item.getDefaultVAT();
		return Math.round((item.getUnitPrice() == null ? 0 : item.getUnitPrice()) * (1 + vat / 100) * 1000);
	}
}
