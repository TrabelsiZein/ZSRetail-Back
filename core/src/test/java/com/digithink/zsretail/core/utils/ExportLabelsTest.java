package com.digithink.zsretail.core.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.utils.ExportLabels.Lang;

class ExportLabelsTest {

	@Test
	@DisplayName("The language: fr, en, ar, any case, a region allowed; unknown or missing: French, never an error")
	void language() {
		assertEquals(Lang.FR, ExportLabels.lang(null));
		assertEquals(Lang.FR, ExportLabels.lang(""));
		assertEquals(Lang.FR, ExportLabels.lang("xx"));
		assertEquals(Lang.FR, ExportLabels.lang("fr-FR"));
		assertEquals(Lang.EN, ExportLabels.lang(" EN "));
		assertEquals(Lang.EN, ExportLabels.lang("en_GB"));
		assertEquals(Lang.AR, ExportLabels.lang("ar-TN"));
		assertTrue(Lang.AR.rightToLeft());
		assertFalse(Lang.FR.rightToLeft());
	}

	@Test
	@DisplayName("Every label has its three texts; the values replaced; an unknown key is a programming error")
	void everyLabel() {
		for (Map.Entry<String, String[]> label : ExportLabels.all().entrySet()) {
			assertEquals(3, label.getValue().length, label.getKey());
			for (String text : label.getValue()) {
				assertFalse(text == null || text.trim().isEmpty(), label.getKey());
			}
		}
		assertEquals("Fichier limité à 5 lignes : les 5 premières sur 9. Resserrez les filtres pour avoir le reste.",
				ExportLabels.format(Lang.FR, "common.cut", 5, 9));
		assertEquals("Cards: 3", ExportLabels.format(Lang.EN, "convention.cards", 3));
		assertEquals("المجموع", ExportLabels.get(Lang.AR, "common.total"));
		assertThrows(IllegalArgumentException.class, () -> ExportLabels.get(Lang.FR, "no.such.key"));
	}
}
