package com.digithink.zsretail.connector.zen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.connector.zen.mapper.ZenMapper;
import com.digithink.zsretail.core.erp.service.ItemVariant;
import com.digithink.zsretail.core.model.PromotionTargetsScriptTest;
import com.digithink.zsretail.erp.api.dto.ErpItemDTO;

/**
 * 3.12.0 (ZEN): the first choice out of the variant descriptions. db/3.12.0/update.sql, section zen-first-choice, holds the
 * pairs of the connector, and an item it has written is the one the connector gives: the catalogue import finds no change.
 */
class ZenFirstChoiceScriptTest {

	@Test
	@DisplayName("The section has the connector's two pairs, code and description together, and touches only"
			+ " variant_description, only where the connector had built it")
	void samePairs() throws Exception {
		String section = PromotionTargetsScriptTest.section("3.12.0", "zen-first-choice");
		Matcher pairs = Pattern.compile("p\\.code = '([^']*)' and p\\.label = '([^']*)'").matcher(section);
		int count = 0;
		while (pairs.find()) {
			count++;
			assertTrue(ZenMapper.firstChoice(pairs.group(1), pairs.group(2)), pairs.group());
		}
		assertEquals(2, count, section);
		assertTrue(section.contains("(p.code = '001' and p.label = 'premierchoix') or (p.code = '01' and p.label = '1erchoix')"));
		assertTrue(section.contains("where i.nav_item_no is not null and"), "no item of an ERP without variants");
		assertTrue(section.contains("and i.variant_description collate latin1_general_bin2 ="
				+ " stuff(p.size_part + p.color_part + p.choice_part, 1, 3, '')"), "only the text the connector had built");
		assertEquals(1, section.split(" set ", -1).length - 1, "one update");
		assertFalse(section.contains("updated_at"), "the item is not marked as changed");
	}

	@Test
	@DisplayName("An item after the section equals the connector's (the import's comparison); before it, it does not")
	void importSeesNoChange() {
		same("001", "Premier choix", "Taille STD", "Gris", "Taille STD / Gris");
		same("01", "1er Choix", "Taille STD", "Gris", "Taille STD / Gris");
		same("001", "Premier choix", null, null, null);
		ErpItemDTO read = read("001", "Premier choix", "Taille STD", "Gris");
		assertNotEquals(saved(read, "Taille STD / Gris / Premier choix"), ItemVariant.of(read),
				"without the script every item would be written again");
	}

	private static void same(String code, String choice, String size, String color, String written) {
		ErpItemDTO read = read(code, choice, size, color);
		assertEquals(saved(read, written), ItemVariant.of(read));
	}

	private static ErpItemDTO read(String code, String choice, String size, String color) {
		ErpItemDTO read = new ErpItemDTO();
		read.setNavItemNo("A");
		read.setVariantCode("1");
		read.setSizeDescription(size);
		read.setColorDescription(color);
		read.setChoiceCode(code);
		read.setChoiceDescription(choice);
		read.setVariantDescription(ZenMapper.variantDescription(size, color, code, choice));
		return read;
	}

	/** The variant fields of the item in the database, as the import reads them. */
	private static ItemVariant saved(ErpItemDTO read, String variantDescription) {
		return new ItemVariant(read.getNavItemNo(), read.getVariantCode(), variantDescription, null,
				read.getSizeDescription(), null, null, read.getColorDescription(), read.getChoiceCode(),
				read.getChoiceDescription(), null, null, null, null);
	}
}
