package com.digithink.zsretail.store.cashierchange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import javax.persistence.Entity;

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
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.digithink.zsretail.store.cashierchange.model.DrawerCount;
import com.digithink.zsretail.store.cashierchange.repository.CashierChangeRepository;

/**
 * 3.9.0, "passation de caisse": the table cashier_change. Its section of db/3.9.0/update.sql is Hibernate's form, on a
 * store only; on H2 its lines are added and read back in order, and nothing of the entity or the repository edits or
 * deletes one.
 */
class CashierChangeTableTest {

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
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:cashierchange;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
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
		List<Class<?>> classes = new java.util.ArrayList<>();
		for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
			classes.add(Class.forName(entity.getBeanClassName()));
		}
		classes.add(CashierChange.class);
		// the repository's queries read the POS machine of a session
		classes.add(com.digithink.zsretail.store.posmachine.model.SessionPosMachine.class);
		classes.add(com.digithink.zsretail.store.posmachine.model.PosMachine.class);
		classes.add(com.digithink.zsretail.store.rfid.model.RfidReader.class);
		return classes;
	}

	/** The statements Hibernate writes for the table on SQL Server. */
	private static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		Path file = Files.createTempFile("cashier-change-ddl", ".sql");
		try {
			MetadataSources sources = new MetadataSources(registry);
			entities().forEach(sources::addAnnotatedClass);
			Metadata metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
					.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
			return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(line -> line.trim().replaceAll(";$", ""))
					.filter(line -> line.contains(" cashier_change ")).collect(Collectors.toList());
		} finally {
			Files.deleteIfExists(file);
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	@Test
	@DisplayName("The section cashier-change holds every statement Hibernate writes for the table, word for word, on a store")
	void scriptIsHibernatesForm() throws Exception {
		String whole;
		try (InputStream in = getClass().getResourceAsStream("/db/3.9.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		String section = normalised(whole.substring(whole.indexOf("-- >>> section cashier-change"),
				whole.indexOf("-- <<< section cashier-change")).replaceAll("(?m)--.*$", ""));
		List<String> ddl = hibernateDdl();
		assertEquals(8, ddl.size(), "the table, its index and its six links: " + ddl);
		for (String statement : ddl) {
			assertTrue(section.contains(normalised(statement)), "not in the section: " + statement);
		}
		assertTrue(section.contains(
				"if object_id(n'quick_quantity', n'u') is not null and object_id(n'cashier_change', n'u') is null"));
		for (String column : new String[] { "count_state varchar(20)", "counted_by_id bigint", "counted_for_id bigint" }) {
			assertTrue(section.contains("if object_id(n'cashier_change', n'u') is not null and col_length(n'cashier_change', n'"
					+ column.split(" ")[0] + "') is null alter table cashier_change add " + column + " null;"), column);
		}
	}

	private static UserAccount user(Session session, String username) {
		UserAccount user = new UserAccount();
		user.setUsername(username);
		user.setPassword("-");
		user.setFullName(username);
		session.persist(user);
		return user;
	}

	@Test
	@DisplayName("Take, change, leave: added and read back in order, the count of one line, none on the others")
	void addedAndReadBack() {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			UserAccount amira = user(session, "amira");
			UserAccount bilel = user(session, "bilel");
			CashierSession till = new CashierSession();
			till.setSessionNumber("S1");
			till.setCashier(amira);
			LocalDateTime at = LocalDateTime.of(2026, 12, 16, 8, 0);
			till.setOpenedAt(at);
			till.setOpeningCash(200.0);
			session.persist(till);
			CashierChangeRepository changes = new JpaRepositoryFactory(session).getRepository(CashierChangeRepository.class);
			changes.save(CashierChange.leave(till, bilel, bilel, at.plusHours(5),
					DrawerCount.counted(298.0, 300.0, bilel, amira)));
			changes.save(CashierChange.take(till, amira, amira, at, null));
			changes.save(CashierChange.change(till, amira, bilel, bilel, at.plusHours(2), null));
			session.flush();
			session.clear();

			List<CashierChange> read = changes.findBySessionIdOrderByChangedAtAscIdAsc(till.getId());
			assertEquals(Arrays.asList(CashierChangeType.TAKE, CashierChangeType.CHANGE, CashierChangeType.LEAVE),
					read.stream().map(CashierChange::getType).collect(Collectors.toList()));
			assertNull(read.get(0).getOldCashier());
			assertEquals("amira", read.get(1).getOldCashier().getUsername());
			assertEquals("bilel", read.get(1).getNewCashier().getUsername());
			assertNull(read.get(2).getNewCashier());
			assertNull(read.get(1).getCountedCash());
			assertNull(read.get(1).getExpectedCash());
			assertNull(read.get(1).getCountState());
			CashierChange counted = read.get(2);
			assertEquals(CountState.COUNTED, counted.getCountState());
			assertEquals(298.0, counted.getCountedCash(), 0);
			assertEquals(300.0, counted.getExpectedCash(), 0);
			assertEquals("bilel", counted.getCountedBy().getUsername());
			assertEquals("amira", counted.getCountedFor().getUsername());
			session.getTransaction().rollback();
		}
	}

	@Test
	@DisplayName("Append-only: no setter, no delete or update method; a line without its cashier or its session is refused")
	void appendOnly() {
		for (Method method : CashierChange.class.getMethods()) {
			assertTrue(!method.getName().startsWith("set"), method.getName());
		}
		assertEquals(Arrays.asList("findBySessionIdOrderByChangedAtAscIdAsc", "linesOf", "recordedBy", "save",
				"sessionsOpenedForOthers"),
				Arrays.stream(CashierChangeRepository.class.getMethods()).map(Method::getName).sorted()
						.collect(Collectors.toList()));
		LocalDateTime now = LocalDateTime.now();
		UserAccount user = new UserAccount();
		assertThrows(IllegalArgumentException.class, () -> CashierChange.take(new CashierSession(), null, user, now, null));
		assertThrows(IllegalArgumentException.class, () -> CashierChange.change(new CashierSession(), null, user, user, now,
				null));
		assertThrows(IllegalArgumentException.class, () -> CashierChange.leave(null, user, user, now, null));
	}
}
