package com.digithink.zsretail.connector.zen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.connector.zen.mapper.ZenMapper;
import com.digithink.zsretail.core.erp.service.ItemVariant;
import com.digithink.zsretail.core.model.PromotionTargetsScriptTest;
import com.digithink.zsretail.erp.api.dto.ErpItemDTO;

/**
 * 3.13.0 (ZEN): no choice in the variant descriptions. db/3.13.0/update.sql, section zen-choice, writes what the connector now
 * gives: the catalogue import finds no change.
 */
class ZenChoiceScriptTest {

	@Test
	@DisplayName("The section takes out only the item's own choice, letter for letter, at the end, and touches only"
			+ " variant_description")
	void ownChoiceOnly() throws Exception {
		String section = PromotionTargetsScriptTest.section("3.13.0", "zen-choice");
		assertTrue(section.contains("where i.nav_item_no is not null and p.choice <> ''"), "no item of an ERP without variants");
		assertTrue(section.contains("(p.saved = p.choice or right(p.saved, len(p.choice) + 3) = ' / ' + p.choice)"), section);
		assertTrue(section.contains("and p.saved <> p.size_color"), "run again: a colour named as the choice stays");
		assertEquals(1, section.split(" set ", -1).length - 1, "one update");
		assertFalse(section.contains("updated_at ="), "the item is not marked as changed");
	}

	@Test
	@DisplayName("An item after the section equals the connector's (the import's comparison); before it, it does not")
	void importSeesNoChange() {
		ErpItemDTO read = read("002", "2e choix", "Taille 39", "Marron");
		assertEquals(saved(read, "Taille 39 / Marron"), ItemVariant.of(read));
		assertNotEquals(saved(read, "Taille 39 / Marron / 2e choix"), ItemVariant.of(read));
		ErpItemDTO choiceOnly = read("002", "2e choix", null, null);
		assertEquals(saved(choiceOnly, null), ItemVariant.of(choiceOnly));
	}

	private static ErpItemDTO read(String code, String choice, String size, String color) {
		ErpItemDTO read = new ErpItemDTO();
		read.setNavItemNo("A");
		read.setVariantCode("1");
		read.setSizeDescription(size);
		read.setColorDescription(color);
		read.setChoiceCode(code);
		read.setChoiceDescription(choice);
		read.setVariantDescription(ZenMapper.variantDescription(size, color));
		return read;
	}

	/** The variant fields of the item in the database, as the import reads them. */
	private static ItemVariant saved(ErpItemDTO read, String variantDescription) {
		return new ItemVariant(read.getNavItemNo(), read.getVariantCode(), variantDescription, null,
				read.getSizeDescription(), null, null, read.getColorDescription(), read.getChoiceCode(),
				read.getChoiceDescription(), null, null, null, null);
	}
}
