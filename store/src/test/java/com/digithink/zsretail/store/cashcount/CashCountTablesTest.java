package com.digithink.zsretail.store.cashcount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import javax.persistence.Entity;
import javax.persistence.PersistenceException;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Configuration;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.TargetType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.store.cashcount.model.CashCountDetail;
import com.digithink.zsretail.store.cashcount.model.CashCountStep;
import com.digithink.zsretail.store.cashcount.model.CashDenomination;
import com.digithink.zsretail.store.cashcount.model.DenominationType;
import com.digithink.zsretail.store.cashcount.repository.CashCountDetailRepository;
import com.digithink.zsretail.store.cashcount.repository.CashDenominationRepository;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;

/**
 * 3.11.0, cash counted by notes and coins: the tables cash_denomination and cash_count_detail. Their section of
 * db/3.11.0/update.sql is Hibernate's form, on a store only; on H2 the lines are written and read back, a note and a coin of
 * the same value live together, and nothing deletes a line of the list nor edits a count.
 */
class CashCountTablesTest {

	private static SessionFactory sessions;

	@BeforeAll
	static void database() throws Exception {
		Configuration configuration = new Configuration();
		for (Class<?> entity : entities()) {
			configuration.addAnnotatedClass(entity);
		}
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:cashcount;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	private static List<Class<?>> entities() throws Exception {
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		List<Class<?>> classes = new ArrayList<>();
		for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
			classes.add(Class.forName(entity.getBeanClassName()));
		}
		classes.add(CashierChange.class);
		classes.add(CashDenomination.class);
		classes.add(CashCountDetail.class);
		return classes;
	}

	/** The statements Hibernate writes for the two tables on SQL Server. */
	private static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		Path file = Files.createTempFile("cash-count-ddl", ".sql");
		try {
			MetadataSources sources = new MetadataSources(registry);
			entities().forEach(sources::addAnnotatedClass);
			Metadata metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
					.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
			return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(line -> line.trim().replaceAll(";$", ""))
					.filter(line -> line.contains(" cash_denomination ") || line.contains(" cash_count_detail "))
					.collect(Collectors.toList());
		} finally {
			Files.deleteIfExists(file);
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	@Test
	@DisplayName("The section cash-count holds every statement Hibernate writes for the two tables, word for word, on a store")
	void scriptIsHibernatesForm() throws Exception {
		String whole;
		try (InputStream in = getClass().getResourceAsStream("/db/3.11.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		String section = normalised(whole.substring(whole.indexOf("-- >>> section cash-count"),
				whole.indexOf("-- <<< section cash-count")).replaceAll("(?m)--.*$", ""));
		List<String> ddl = hibernateDdl();
		assertEquals(6, ddl.size(), "two tables, the unique key, the index and the two links: " + ddl);
		for (String statement : ddl) {
			assertTrue(section.contains(normalised(statement)), "not in the section: " + statement);
		}
		for (String table : new String[] { "cash_denomination", "cash_count_detail" }) {
			assertTrue(section.contains("if object_id(n'quick_quantity', n'u') is not null and object_id(n'" + table
					+ "', n'u') is null create table " + table), table);
		}
	}

	@Test
	@DisplayName("Written and read back: the values to the millime, 5 dinars as a note and as a coin, once each")
	void writtenAndReadBack() {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			JpaRepositoryFactory factory = new JpaRepositoryFactory(session);
			CashDenominationRepository list = factory.getRepository(CashDenominationRepository.class);
			CashCountDetailRepository details = factory.getRepository(CashCountDetailRepository.class);
			assertEquals(0, list.count());
			list.save(new CashDenomination(DenominationType.COIN, new BigDecimal("5.000"), true, 2));
			list.save(new CashDenomination(DenominationType.NOTE, new BigDecimal("5.000"), true, 1));
			list.save(new CashDenomination(DenominationType.COIN, new BigDecimal("0.050"), false, 3));

			UserAccount amira = new UserAccount();
			amira.setUsername("amira");
			amira.setPassword("-");
			amira.setFullName("amira");
			session.persist(amira);
			CashierSession till = new CashierSession();
			till.setSessionNumber("S1");
			till.setCashier(amira);
			till.setOpenedAt(LocalDateTime.of(2026, 12, 21, 8, 0));
			till.setOpeningCash(0.0);
			session.persist(till);
			details.save(CashCountDetail.closing(till, DenominationType.COIN, new BigDecimal("0.050"), 7));
			details.save(CashCountDetail.finalClosing(till, DenominationType.COIN, new BigDecimal("0.050"), 6));
			session.flush();
			session.clear();

			assertEquals(Arrays.asList("NOTE 5.000 true", "COIN 5.000 true", "COIN 0.050 false"),
					list.findAllByOrderByDisplayOrderAscIdAsc().stream()
							.map(l -> l.getType() + " " + l.getFaceValue() + " " + l.getActive()).collect(Collectors.toList()));
			List<CashCountDetail> read = details.findBySessionIdOrderByIdAsc(till.getId());
			assertEquals(Arrays.asList(CashCountStep.CLOSING, CashCountStep.FINAL_CLOSING),
					read.stream().map(CashCountDetail::getStep).collect(Collectors.toList()));
			assertEquals(new BigDecimal("0.050"), read.get(0).getFaceValue());
			assertEquals(7, read.get(0).getQuantity());
			assertNull(read.get(0).getCashierChange());

			assertThrows(PersistenceException.class, () -> {
				list.save(new CashDenomination(DenominationType.NOTE, new BigDecimal("5.000"), true, 9));
				session.flush();
			});
			session.getTransaction().rollback();
		}
	}

	@Test
	@DisplayName("Nothing deletes a line of the list; nothing edits or deletes a count's detail")
	void neverDeleted() {
		assertEquals(Arrays.asList("count", "findAllByOrderByDisplayOrderAscIdAsc", "save"),
				names(CashDenominationRepository.class));
		assertEquals(Arrays.asList("findBySessionIdOrderByIdAsc", "save"), names(CashCountDetailRepository.class));
		for (Method method : CashCountDetail.class.getMethods()) {
			assertTrue(!method.getName().startsWith("set"), method.getName());
		}
	}

	private static List<String> names(Class<?> repository) {
		return Arrays.stream(repository.getMethods()).map(Method::getName).sorted().collect(Collectors.toList());
	}
}
