package com.digithink.zsretail.headoffice.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.digithink.zsretail.core.repository.ItemRepository;

import lombok.Data;

/**
 * 3.14.0, the item part of a row of the Excel files with the lines (docs/modules/list-exports.md): the line as the store
 * sent it, then the variant, the family and the sub-family of the head office's item with that code (the copies do not
 * carry them; none for a code the head office does not know).
 */
@Data
public abstract class ExportItemRow {

	/** Codes per IN list (SQL Server takes 2,100 parameters). */
	private static final int BLOCK = 1000;

	private String itemCode;
	private String itemName;
	private String variantDescription;
	private String familyName;
	private String subFamilyName;
	private String sellerCode;
	private String sellerName;
	private BigDecimal quantity;
	private Double unitPrice;
	private Double unitPriceIncludingVat;
	private Double lineTotal;
	private Double lineTotalIncludingVat;

	/** One query per 1,000 different codes. */
	static void fill(ItemRepository items, List<? extends ExportItemRow> rows) {
		Set<String> wanted = new LinkedHashSet<>();
		for (ExportItemRow row : rows) {
			if (row.getItemCode() != null) {
				wanted.add(row.getItemCode());
			}
		}
		List<String> codes = new ArrayList<>(wanted);
		Map<String, Object[]> byCode = new HashMap<>();
		for (int from = 0; from < codes.size(); from += BLOCK) {
			for (Object[] item : items.variantAndFamilies(codes.subList(from, Math.min(from + BLOCK, codes.size())))) {
				byCode.put((String) item[0], item);
			}
		}
		for (ExportItemRow row : rows) {
			Object[] item = byCode.get(row.getItemCode());
			if (item != null) {
				row.setVariantDescription((String) item[1]);
				row.setFamilyName((String) item[2]);
				row.setSubFamilyName((String) item[3]);
			}
		}
	}
}
