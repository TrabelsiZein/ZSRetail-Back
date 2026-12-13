package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.TargetType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.ReturnLineCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoTicket;

/**
 * 3.7.0, exchange part 1d: the head office keeps an exchange's link and the credit given up as the store sent them
 * (ho_ticket.exchange_return_number, ho_return.exchange_sales_number varchar(50), ho_return.voucher_forfeited_amount),
 * as Hibernate writes them and as db/3.7.0/update.sql section ho-exchange adds them; HoSalesCopyMapper stores what the
 * store sent, nothing from an older store.
 */
class HoExchangeColumnsTest {

	@Test
	@DisplayName("Hibernate's columns and the section's are the same, guarded")
	void sameColumns() throws Exception {
		List<String> ddl = hibernateDdl();
		String section = normalised(section("ho-exchange"));
		String[][] columns = { { "ho_ticket", "exchange_return_number", "varchar(50)" },
				{ "ho_return", "exchange_sales_number", "varchar(50)" },
				{ "ho_return", "voucher_forfeited_amount", "double precision" } };
		for (String[] c : columns) {
			assertEquals(c[1] + " " + c[2], column(table(ddl, c[0]), c[1]));
			String statement = "if object_id(n'" + c[0] + "', n'u') is not null and col_length(n'" + c[0] + "', n'" + c[1]
					+ "') is null alter table " + c[0] + " add " + c[1] + " " + c[2] + ";";
			assertTrue(section.contains(statement), statement);
		}
	}

	@Test
	@DisplayName("Exchange 2a: ho_store.foreign_returns, Hibernate's column and the section's, guarded")
	void foreignReturnsColumn() throws Exception {
		String section = normalised(section("ho-foreign-returns"));
		assertEquals("foreign_returns bit", column(table(hibernateDdl(), "ho_store"), "foreign_returns"));
		String statement = "if object_id(n'ho_store', n'u') is not null and col_length(n'ho_store', n'foreign_returns')"
				+ " is null alter table ho_store add foreign_returns bit;";
		assertTrue(section.contains(statement), statement);
	}

	@Test
	@DisplayName("Exchange 2b: the returned lines' columns and the two indexes, Hibernate's and the section's, guarded")
	void returnedLinesColumns() throws Exception {
		List<String> ddl = hibernateDdl();
		String section = normalised(section("ho-returned-lines"));
		String[][] columns = { { "ho_return_line", "original_line_no", "int" },
				{ "ho_return", "original_store_code", "varchar(50)" } };
		for (String[] c : columns) {
			assertEquals(c[1] + " " + c[2], column(table(ddl, c[0]), c[1]));
			String statement = "if object_id(n'" + c[0] + "', n'u') is not null and col_length(n'" + c[0] + "', n'" + c[1]
					+ "') is null alter table " + c[0] + " add " + c[1] + " " + c[2] + ";";
			assertTrue(section.contains(statement), statement);
		}
		String[][] indexes = { { "ix_ho_ticket_sales_number", "ho_ticket", "sales_number" },
				{ "ix_ho_return_original_sales_number", "ho_return", "original_sales_number" } };
		for (String[] i : indexes) {
			String create = "create index " + i[0] + " on " + i[1] + " (" + i[2] + ");";
			assertTrue(ddl.contains(create), "Hibernate: " + create);
			assertTrue(section.contains("if object_id(n'" + i[1] + "', n'u') is not null and not exists (select 1 from"
					+ " sys.indexes where name = n'" + i[0] + "' and object_id = object_id(n'" + i[1] + "')) " + create),
					"section: " + create);
		}
	}

	@Test
	@DisplayName("Exchange 2b: the mapper stores originalStoreCode and originalLineNo; a copy without them keeps those received")
	void mapperKeepsPositions() {
		ReturnCopyDTO live = new ReturnCopyDTO();
		live.setReturnNumber("R-9");
		live.setOriginalStoreCode("STORE-D");
		ReturnLineCopyDTO line = new ReturnLineCopyDTO();
		line.setItemCode("A");
		line.setOriginalLineNo(2);
		live.getLines().add(line);
		HoReturn row = new HoReturn();
		HoSalesCopyMapper.apply(row, live);
		assertEquals("STORE-D", row.getOriginalStoreCode());
		assertEquals(Integer.valueOf(2), row.getLines().get(0).getOriginalLineNo());

		ReturnCopyDTO pushed = new ReturnCopyDTO(); // the push after the switch was turned off: no positions
		pushed.setReturnNumber("R-9");
		ReturnLineCopyDTO plain = new ReturnLineCopyDTO();
		plain.setItemCode("A");
		pushed.getLines().add(plain);
		HoSalesCopyMapper.apply(row, pushed);
		assertEquals("STORE-D", row.getOriginalStoreCode(), "kept");
		assertEquals(Integer.valueOf(2), row.getLines().get(0).getOriginalLineNo(), "kept for the same line");

		ReturnLineCopyDTO other = new ReturnLineCopyDTO();
		other.setItemCode("B"); // another item at that place: not the same line
		pushed.getLines().set(0, other);
		HoSalesCopyMapper.apply(row, pushed);
		assertNull(row.getLines().get(0).getOriginalLineNo());

		ReturnCopyDTO older = new ReturnCopyDTO();
		older.setReturnNumber("R-1");
		String json = toJson(older);
		assertTrue(!json.contains("originalStoreCode") && !json.contains("originalLineNo"), json);
	}

	@Test
	@DisplayName("Exchange 2e: the loyalty columns, Hibernate's and the section's, guarded")
	void loyaltyReturnsColumns() throws Exception {
		List<String> ddl = hibernateDdl();
		String section = normalised(section("ho-loyalty-returns"));
		String[][] columns = { { "ho_ticket", "loyalty_earn_base", "double precision" },
				{ "ho_ticket_line", "loyalty_eligible", "bit" }, { "ho_return", "loyalty_points_reversed", "int" },
				{ "ho_return", "loyalty_points_given_back", "int" } };
		for (String[] c : columns) {
			assertEquals(c[1] + " " + c[2], column(table(ddl, c[0]), c[1]));
			String statement = "if object_id(n'" + c[0] + "', n'u') is not null and col_length(n'" + c[0] + "', n'" + c[1]
					+ "') is null alter table " + c[0] + " add " + c[1] + " " + c[2] + ";";
			assertTrue(section.contains(statement), statement);
		}
	}

	@Test
	@DisplayName("Exchange 2e: the mapper stores the earn base, the line that earned none and a return's points; a later"
			+ " copy without points keeps those received; a copy without them has no such key in its JSON")
	void mapperStoresLoyalty() {
		TicketCopyDTO ticket = new TicketCopyDTO();
		ticket.setSalesNumber("S-4");
		ticket.setLoyaltyEarnBase(87.5);
		com.digithink.zsretail.core.link.dto.TicketLineCopyDTO promoted = new com.digithink.zsretail.core.link.dto.TicketLineCopyDTO();
		promoted.setItemCode("B");
		promoted.setLoyaltyEligible(false);
		ticket.getLines().add(promoted);
		HoTicket row = new HoTicket();
		HoSalesCopyMapper.apply(row, ticket);
		assertEquals(87.5, row.getLoyaltyEarnBase());
		assertEquals(Boolean.FALSE, row.getLines().get(0).getLoyaltyEligible());

		ReturnCopyDTO live = new ReturnCopyDTO();
		live.setReturnNumber("R-4");
		live.setLoyaltyPointsReversed(45);
		live.setLoyaltyPointsGivenBack(500);
		HoReturn returned = new HoReturn();
		HoSalesCopyMapper.apply(returned, live);
		assertEquals(Integer.valueOf(45), returned.getLoyaltyPointsReversed());
		assertEquals(Integer.valueOf(500), returned.getLoyaltyPointsGivenBack());
		ReturnCopyDTO pushed = new ReturnCopyDTO();
		pushed.setReturnNumber("R-4");
		HoSalesCopyMapper.apply(returned, pushed);
		assertEquals(Integer.valueOf(45), returned.getLoyaltyPointsReversed(), "kept");
		assertEquals(Integer.valueOf(500), returned.getLoyaltyPointsGivenBack(), "kept");

		TicketCopyDTO older = new TicketCopyDTO();
		older.setSalesNumber("S-5");
		older.getLines().add(new com.digithink.zsretail.core.link.dto.TicketLineCopyDTO());
		String json = toJson(older) + toJson(pushed);
		assertTrue(!json.contains("loyaltyEarnBase") && !json.contains("loyaltyEligible")
				&& !json.contains("loyaltyPointsReversed") && !json.contains("loyaltyPointsGivenBack"), json);
	}

	private static String toJson(Object value) {
		try {
			return new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().writeValueAsString(value);
		} catch (com.fasterxml.jackson.core.JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	@DisplayName("Exchange 3a: ho_store.foreign_vouchers, Hibernate's column and the section's, guarded")
	void foreignVouchersColumn() throws Exception {
		String section = normalised(section("ho-foreign-vouchers"));
		assertEquals("foreign_vouchers bit", column(table(hibernateDdl(), "ho_store"), "foreign_vouchers"));
		String statement = "if object_id(n'ho_store', n'u') is not null and col_length(n'ho_store', n'foreign_vouchers')"
				+ " is null alter table ho_store add foreign_vouchers bit;";
		assertTrue(section.contains(statement), statement);
	}

	@Test
	@DisplayName("The mapper stores the link and the given-up credit; none from an older store's copy")
	void mapperStoresThem() {
		TicketCopyDTO ticket = new TicketCopyDTO();
		ticket.setSalesNumber("S-2");
		ticket.setExchangeReturnNumber("R-1");
		HoTicket row = new HoTicket();
		HoSalesCopyMapper.apply(row, ticket);
		assertEquals("R-1", row.getExchangeReturnNumber());

		ReturnCopyDTO back = new ReturnCopyDTO();
		back.setReturnNumber("R-1");
		back.setExchangeSalesNumber("S-2");
		back.setVoucherForfeitedAmount(12.5);
		HoReturn returned = new HoReturn();
		HoSalesCopyMapper.apply(returned, back);
		assertEquals("S-2", returned.getExchangeSalesNumber());
		assertEquals(12.5, returned.getVoucherForfeitedAmount());

		TicketCopyDTO older = new TicketCopyDTO();
		older.setSalesNumber("S-3");
		HoTicket plain = new HoTicket();
		HoSalesCopyMapper.apply(plain, older);
		assertNull(plain.getExchangeReturnNumber());
	}

	@Test
	@DisplayName("A copy without an exchange has no exchange key in its JSON (its hash as before); an unknown key is ignored")
	void jsonOfBefore() throws Exception {
		com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
		ReturnCopyDTO back = new ReturnCopyDTO();
		back.setReturnNumber("R-1");
		String text = json.writeValueAsString(back);
		assertTrue(!text.contains("exchange") && !text.contains("Forfeited"), text);
		TicketCopyDTO read = json.readValue("{\"salesNumber\":\"S-1\",\"aFieldOfLater\":true}", TicketCopyDTO.class);
		assertEquals("S-1", read.getSalesNumber());
	}

	private static String column(String createTable, String name) {
		Matcher m = Pattern.compile("[(,] ?(" + name + " [^,)]*\\)?)").matcher(createTable);
		assertTrue(m.find(), createTable);
		return m.group(1).trim();
	}

	private static String table(List<String> ddl, String name) {
		List<String> found = ddl.stream().filter(s -> s.startsWith("create table " + name + " ")).collect(Collectors.toList());
		assertEquals(1, found.size(), name);
		return found.get(0);
	}

	private static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		try {
			MetadataSources sources = new MetadataSources(registry);
			ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
			scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
			for (String base : new String[] { "com.digithink.zsretail.core.model", "com.digithink.zsretail.headoffice.model" }) {
				for (BeanDefinition entity : scan.findCandidateComponents(base)) {
					sources.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
				}
			}
			Metadata metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			Path file = Files.createTempFile("ho-exchange-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(HoExchangeColumnsTest::normalised)
						.collect(Collectors.toList());
			} finally {
				Files.deleteIfExists(file);
			}
		} finally {
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static String section(String name) throws Exception {
		String whole;
		try (InputStream in = HoExchangeColumnsTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name);
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}
}
