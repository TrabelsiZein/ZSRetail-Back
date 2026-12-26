package com.digithink.zsretail.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import javax.persistence.Table;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 3.12.0, the speed of the till's search: the two indexes of db/3.12.0/update.sql, section item-speed. They are in the script
 * only: written on the entity, Hibernate would create them without their included columns and the script would find them there.
 */
class ItemPosIndexesTest {

	@Test
	@DisplayName("Each index is created when missing, on item, and the section writes no row")
	void guarded() throws Exception {
		String section = section("3.12.0", "item-speed");
		for (String create : new String[] {
				"create index ix_item_pos_name on item (name) include (item_code, active, show_in_pos, unit_price, item_sub_family_id)",
				"create index ix_item_pos_place on item (item_sub_family_id, section_code, item_family_id) include (category_code,"
						+ " division_code, active, show_in_pos, unit_price)",
				"create index ix_item_lines on item (nav_item_no) include (item_code, name, barcode, active, unit_price, defaultvat,"
						+ " item_family_id, item_sub_family_id, category_code, section_code, division_code)" }) {
			String name = create.split(" ")[2];
			assertTrue(section.contains("if not exists (select 1 from sys.indexes where name = n'" + name
					+ "' and object_id = object_id(n'item')) " + create), section);
		}
		assertFalse(section.contains("insert ") || section.contains("update ") || section.contains("stock_quantity"),
				"no row written, nothing a sale changes");
	}

	@Test
	@DisplayName("3.13.0: the index of the search by article, the same way")
	void articleIndex() throws Exception {
		assertEquals("if not exists (select 1 from sys.indexes where name = n'ix_item_pos_article' and object_id = object_id(n'item'))"
				+ " create index ix_item_pos_article on item (name, nav_item_no); go", section("3.13.0", "pos-variants"));
	}

	@Test
	@DisplayName("Not declared on the entity (Hibernate knows no included column)")
	void notOnTheEntity() {
		assertEquals(0, Arrays.stream(Item.class.getAnnotation(Table.class).indexes())
				.filter(index -> index.name().startsWith("ix_item_pos_") || index.name().equals("ix_item_lines")).count());
	}

	private static String section(String version, String name) throws Exception {
		try (InputStream in = ItemPosIndexesTest.class.getResourceAsStream("/db/" + version + "/update.sql")) {
			String script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			String section = script.substring(script.indexOf("-- >>> section " + name),
					script.indexOf("-- <<< section " + name));
			return section.replaceAll("(?m)^\\s*--.*$", "").toLowerCase().replaceAll("\\s+", " ").trim();
		}
	}
}
