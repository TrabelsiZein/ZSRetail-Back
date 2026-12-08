package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.headoffice.model.HoConventionColumnsTest;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.7.0, loyalty members step 1 clean-up: the names of a ticket copy at the head office (ho_ticket.customer_name,
 * cashier_name, loyalty_member_name) are nvarchar(255) in Hibernate's DDL and in db/3.7.0/update.sql (section
 * arabic-names, each column changed from varchar keeping its nullability), and an Arabic name sent by a store reaches
 * them as it is: the copy's JSON in UTF-8 (as on the link), read by the head office, written on the HoTicket.
 */
class ArabicNameColumnsTest {

	private static final String[] COLUMNS = { "customer_name", "cashier_name", "loyalty_member_name" };

	@Test
	@DisplayName("ho_ticket's three names: nvarchar(255) in Hibernate's DDL, changed by the section from varchar")
	void columns() throws Exception {
		List<String> ddl = HoConventionColumnsTest.hibernateDdl();
		List<String> tables = ddl.stream().filter(s -> s.startsWith("create table ho_ticket ")).collect(Collectors.toList());
		assertEquals(1, tables.size());
		String section = normalised(section("arabic-names"));
		for (String name : COLUMNS) {
			Matcher m = Pattern.compile("[(,] ?(" + name + " [a-z0-9]+(\\(\\d+\\))?)").matcher(tables.get(0));
			assertTrue(m.find(), name);
			assertEquals(name + " nvarchar(255)", m.group(1), "Hibernate: " + name);
			String guard = "if exists (select 1 from sys.columns where object_id = object_id(n'ho_ticket') and name = n'"
					+ name + "' and system_type_id = type_id(n'varchar') and max_length between 1 and 255 and is_nullable = ";
			assertTrue(section.contains(guard + "0) alter table ho_ticket alter column " + name + " nvarchar(255) not null;"),
					name + " not null");
			assertTrue(section.contains(guard + "1) alter table ho_ticket alter column " + name + " nvarchar(255) null;"),
					name + " null");
		}
	}

	@Test
	@DisplayName("A store's ticket copy with Arabic names (member, customer, cashier): the head office's ticket keeps them")
	void arabicNamesReachTheTicket() throws Exception {
		TicketCopyDTO sent = new TicketCopyDTO();
		sent.setSalesNumber("RS01-20261207-0001");
		sent.setLoyaltyCardNumber("ZEN00012345");
		sent.setLoyaltyMemberName("سامي بن علي");
		sent.setCustomerName("شركة الأمل");
		sent.setCashierName("ليلى الطرابلسي");
		ObjectMapper json = new ObjectMapper().findAndRegisterModules();
		byte[] body = json.writeValueAsBytes(sent); // UTF-8, as the link sends it
		TicketCopyDTO received = json.readValue(new String(body, StandardCharsets.UTF_8), TicketCopyDTO.class);

		HoTicket ticket = new HoTicket();
		HoSalesCopyMapper.apply(ticket, received);
		assertEquals("سامي بن علي", ticket.getLoyaltyMemberName());
		assertEquals("شركة الأمل", ticket.getCustomerName());
		assertEquals("ليلى الطرابلسي", ticket.getCashierName());
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static String section(String name) throws Exception {
		String whole;
		try (InputStream in = ArabicNameColumnsTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name);
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}
}
