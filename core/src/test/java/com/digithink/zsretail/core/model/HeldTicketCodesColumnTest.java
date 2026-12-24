package com.digithink.zsretail.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import javax.persistence.Column;

import org.hibernate.annotations.Nationalized;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/** 3.12.0: the promo codes kept with a held ticket: the column, what it holds, what the JSON says. */
class HeldTicketCodesColumnTest {

	private final SalesHeader ticket = new SalesHeader();

	@Test
	@DisplayName("The codes in their order, each once, trimmed; none: null in the database")
	void kept() {
		assertEquals(List.of(), ticket.getAppliedCodes());
		ticket.setAppliedCodes(Arrays.asList("T2L10", " SOLDE, 5 % ", "T2L10", "", null, "ÉTÉ"));
		assertEquals(List.of("T2L10", "SOLDE, 5 %", "ÉTÉ"), ticket.getAppliedCodes());
		ticket.setAppliedCodes(List.of());
		assertNull(ticket.getAppliedCodesText());
		ticket.setAppliedCodes(null);
		assertNull(ticket.getAppliedCodesText());
	}

	@Test
	@DisplayName("More codes than the column holds: the first ones whole, never a code cut, never more than the column")
	void tooMany() {
		String[] codes = new String[12];
		Arrays.setAll(codes, i -> String.format("%0100d", i));
		ticket.setAppliedCodes(Arrays.asList(codes));
		assertEquals(Arrays.asList(codes).subList(0, 9), ticket.getAppliedCodes());
		assertTrue(ticket.getAppliedCodesText().length() <= SalesHeader.APPLIED_CODES_LENGTH);
	}

	@Test
	@DisplayName("The JSON of a ticket: the codes when there are some, else as before; never the column's text")
	void json() throws Exception {
		ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
		assertFalse(json.writeValueAsString(ticket).contains("appliedCodes"));
		ticket.setAppliedCodes(List.of("T2L10"));
		String text = json.writeValueAsString(ticket);
		assertTrue(text.contains("\"appliedCodes\":[\"T2L10\"]"));
		assertFalse(text.contains("appliedCodesText"));
	}

	@Test
	@DisplayName("The script adds the column as the entity maps it, once, on a database that has the table")
	void script() throws Exception {
		java.lang.reflect.Field field = SalesHeader.class.getDeclaredField("appliedCodesText");
		Column column = field.getAnnotation(Column.class);
		assertTrue(field.isAnnotationPresent(Nationalized.class));
		try (InputStream in = getClass().getResourceAsStream("/db/3.12.0/update.sql")) {
			String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
			assertTrue(sql.contains("IF OBJECT_ID(N'sales_header', N'U') IS NOT NULL AND COL_LENGTH(N'sales_header', N'" + column.name()
					+ "') IS NULL alter table sales_header add " + column.name() + " nvarchar(" + column.length() + ");"));
		}
	}
}
