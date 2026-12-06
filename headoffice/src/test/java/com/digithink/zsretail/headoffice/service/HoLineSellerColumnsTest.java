package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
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
import com.digithink.zsretail.core.link.dto.TicketLineCopyDTO;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoTicket;

/**
 * 3.7.0, sellers B6 (decision 8): the head office keeps the seller's code and name of each copied ticket and return line
 * (ho_ticket_line, ho_return_line: seller_code nvarchar(20), seller_name nvarchar(100), nullable), as Hibernate writes
 * them and as db/3.7.0/update.sql section ho-line-seller adds them; HoSalesCopyMapper stores what the store sent.
 */
class HoLineSellerColumnsTest {

	@Test
	@DisplayName("Hibernate's ho_ticket_line and ho_return_line have seller_code nvarchar(20), seller_name nvarchar(100);"
			+ " the section adds the same, guarded")
	void sameColumns() throws Exception {
		List<String> ddl = hibernateDdl();
		String section = normalised(section("ho-line-seller"));
		for (String table : new String[] { "ho_ticket_line", "ho_return_line" }) {
			String create = table(ddl, table);
			assertEquals("seller_code nvarchar(20)", column(create, "seller_code"));
			assertEquals("seller_name nvarchar(100)", column(create, "seller_name"));
			for (String[] c : new String[][] { { "seller_code", "nvarchar(20)" }, { "seller_name", "nvarchar(100)" } }) {
				String statement = "if object_id(n'" + table + "', n'u') is not null and col_length(n'" + table + "', n'"
						+ c[0] + "') is null alter table " + table + " add " + c[0] + " " + c[1] + ";";
				assertTrue(section.contains(statement), statement);
			}
		}
	}

	@Test
	@DisplayName("The mapper stores each line's seller as sent; none for a line without one")
	void mapperStoresThem() {
		TicketCopyDTO ticket = new TicketCopyDTO();
		ticket.setSalesNumber("S-1");
		ticket.setLines(new ArrayList<>(Arrays.asList(ticketLine(1, "S01", "Sami Ben Ali"), ticketLine(2, null, null))));
		HoTicket row = new HoTicket();
		HoSalesCopyMapper.apply(row, ticket);
		assertEquals("S01", row.getLines().get(0).getSellerCode());
		assertEquals("Sami Ben Ali", row.getLines().get(0).getSellerName());
		assertNull(row.getLines().get(1).getSellerCode());

		ReturnCopyDTO back = new ReturnCopyDTO();
		back.setReturnNumber("R-1");
		ReturnLineCopyDTO line = new ReturnLineCopyDTO();
		line.setLineNo(1);
		line.setQuantity(BigDecimal.ONE);
		line.setSellerCode("S02");
		line.setSellerName("Amel");
		back.setLines(new ArrayList<>(Arrays.asList(line)));
		HoReturn returned = new HoReturn();
		HoSalesCopyMapper.apply(returned, back);
		assertEquals("S02", returned.getLines().get(0).getSellerCode());
		assertEquals("Amel", returned.getLines().get(0).getSellerName());
	}

	private static TicketLineCopyDTO ticketLine(int no, String code, String name) {
		TicketLineCopyDTO line = new TicketLineCopyDTO();
		line.setLineNo(no);
		line.setQuantity(BigDecimal.ONE);
		line.setSellerCode(code);
		line.setSellerName(name);
		return line;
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
			Path file = Files.createTempFile("ho-line-seller-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(HoLineSellerColumnsTest::normalised)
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
		try (InputStream in = HoLineSellerColumnsTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name);
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}
}
