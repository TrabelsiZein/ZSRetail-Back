package com.digithink.zsretail.store.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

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
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.store.transfer.model.TransferReception;
import com.digithink.zsretail.store.transfer.model.TransferReceptionLine;
import com.digithink.zsretail.store.transfer.model.TransferReceptionStatus;
import com.digithink.zsretail.store.transfer.repository.TransferReceptionLineRepository;
import com.digithink.zsretail.store.transfer.repository.TransferReceptionRepository;

/**
 * 3.6.0, Réception transfert, step B2: the two tables.
 * <ul>
 * <li>db/3.6.0/update.sql creates them in Hibernate's form: every statement Hibernate itself writes for SQL
 * Server (SQLServer2012Dialect, Spring's naming, as a start) is in the script, word for word. So a start with
 * ddl-auto=update finds every column and constraint and adds nothing; the script adds what Hibernate cannot write, the
 * filtered unique index ux_transfer_reception_open, and the defaults;</li>
 * <li>on H2 (made by Hibernate): the defaults of a new row, one row per reception and ERP line, a line needs its
 * reception, the text kept as typed (nvarchar), and the repositories' queries.</li>
 * </ul>
 */
class TransferReceptionTableTest {

	/** The section transfer-reception of this script (transfer-reception.sql of its own during the development). */
	private static final String SCRIPT = "/db/3.6.0/update.sql";

	private static SessionFactory sessions;

	@BeforeAll
	static void database() {
		Configuration configuration = new Configuration().addAnnotatedClass(TransferReception.class)
				.addAnnotatedClass(TransferReceptionLine.class);
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:transferreception;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	/** The statements Hibernate writes to create the two tables on SQL Server, one per line, without the ";". */
	static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		try {
			Metadata metadata = new MetadataSources(registry).addAnnotatedClass(TransferReception.class)
					.addAnnotatedClass(TransferReceptionLine.class).getMetadataBuilder()
					.applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			Path file = Files.createTempFile("transfer-reception-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				List<String> statements = new ArrayList<>();
				for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
					String statement = line.trim();
					if (statement.endsWith(";")) {
						statement = statement.substring(0, statement.length() - 1).trim();
					}
					if (!statement.isEmpty()) {
						statements.add(statement);
					}
				}
				return statements;
			} finally {
				Files.deleteIfExists(file);
			}
		} finally {
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	/** Lower case, every run of white space one space: the script may wrap a statement and indent it. */
	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static String script() throws Exception {
		try (InputStream in = TransferReceptionTableTest.class.getResourceAsStream(SCRIPT)) {
			assertTrue(in != null, SCRIPT + " on the class path");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	/** The script's section transfer-reception, between its ">>> section" and "<<< section" lines. */
	private static String section() throws Exception {
		String script = script();
		int start = script.indexOf("-- >>> section transfer-reception");
		int end = script.indexOf("-- <<< section transfer-reception");
		assertTrue(start >= 0 && end > start, "the section transfer-reception in " + SCRIPT);
		return script.substring(start, end);
	}

	@Test
	@DisplayName("db/3.6.0/update.sql holds every statement Hibernate writes for the two tables (SQL Server),"
			+ " word for word")
	void scriptIsHibernatesForm() throws Exception {
		List<String> ddl = hibernateDdl();
		assertEquals(6, ddl.size(), "two tables, two indexes, the unique key and the foreign key: " + ddl);
		String script = normalised(script());
		for (String statement : ddl) {
			assertTrue(script.contains(normalised(statement)), "not in " + SCRIPT + ": " + statement);
		}
	}

	@Test
	@DisplayName("Every text column is nvarchar but validated_by and the audit columns; the names of the plan")
	void nvarcharAndNames() throws Exception {
		String ddl = String.join("\n", hibernateDdl());
		assertFalse(ddl.matches("(?s).*\\b(bc_transfer_id|transfer_no|transfer_from_code|transfer_from_name"
				+ "|transfer_to_code|status|bc_receipt_no|last_error|last_error_code|bc_line_id|item_no|variant_code|description"
				+ "|unit_of_measure_code) varchar.*"), ddl);
		assertTrue(ddl.contains("validated_by varchar(255)"), ddl);
		for (String name : new String[] { "create table transfer_reception (", "create table transfer_reception_line (",
				"ix_transfer_reception_created on transfer_reception (created_at desc)",
				"ix_transfer_reception_line_item on transfer_reception_line (reception_id, item_id)",
				"ux_transfer_reception_line unique (reception_id, bc_line_id)", "fk_transfer_reception_line_reception",
				"qty_in_transit numeric(18,3) not null", "qty_counted numeric(18,3) not null",
				"bc_qty_received_before numeric(18,3)" }) {
			assertTrue(ddl.contains(name), name + " in " + ddl);
		}
	}

	@Test
	@DisplayName("The script: a store only (a role holds a till right, never ho_store absent), after 3.5.0, re-runnable,"
			+ " what it did printed; the filtered unique index on the open receptions of a transfer and the two defaults,"
			+ " each only when missing")
	void scriptGuardsAndFilteredIndex() throws Exception {
		String script = normalised(script());
		// a store is a database where a role holds a till right: a store made before the two WARs (2.x) has an empty
		// ho_store table, and was skipped when the script tested it
		assertFalse(normalised(section().replaceAll("(?m)--.*$", "")).contains("ho_store"), "not recognised by ho_store");
		// every statement of the tables is in the section, under its guard
		String section = normalised(section());
		for (String statement : hibernateDdl()) {
			assertTrue(section.contains(normalised(statement)), "not in the section: " + statement);
		}
		for (String expected : new String[] {
				"if not exists (select 1 from app_version where version in ('3.5.0', '3.6.0'))",
				"if object_id(n'transfer_reception', n'u') is null and exists (select 1 from app_role_permission where"
						+ " permission_key like n'till:%')",
				"if object_id(n'transfer_reception_line', n'u') is null and exists (select 1 from app_role_permission where"
						+ " permission_key like n'till:%')",
				"print n'3.6.0 transfer-reception: created ' + @done + n'.'",
				"print n'3.6.0 transfer-reception: everything was already there, nothing changed.'",
				"print n'3.6.0 transfer-reception: no role holds a till right (a head office): nothing changed.'",
				"create unique index ux_transfer_reception_open on transfer_reception (transfer_to_code, transfer_no)"
						+ " where status in (n'in_progress', n'to_verify')",
				"alter table transfer_reception add constraint df_transfer_reception_status default n'in_progress' for status",
				"alter table transfer_reception_line add constraint df_transfer_reception_line_qty_counted default 0 for"
						+ " qty_counted",
				"set noexec off" }) {
			assertTrue(script.contains(expected), expected);
		}
		// every statement Hibernate writes is under a guard: none starts a line of its own at the top level
		for (String statement : hibernateDdl()) {
			int at = script.indexOf(normalised(statement));
			String before = script.substring(Math.max(0, at - 400), at);
			assertTrue(before.contains("if "), "not guarded: " + statement);
		}
		// the open statuses are the enum's: a rename would leave the index on nothing
		assertEquals(Arrays.asList("IN_PROGRESS", "TO_VERIFY", "VALIDATED", "CANCELLED"),
				Arrays.stream(TransferReceptionStatus.values()).map(Enum::name).collect(java.util.stream.Collectors.toList()));
	}

	private static TransferReception reception(String number) {
		TransferReception reception = new TransferReception();
		reception.setBcTransferId("b0a1c2d3-0000-4000-8000-" + String.format("%012d", Math.abs(number.hashCode())));
		reception.setTransferNo(number);
		reception.setTransferFromCode("ENTREPOT");
		reception.setTransferFromName("Entrepôt central — المستودع");
		reception.setTransferToCode("GREMDA");
		reception.setShipmentDate(LocalDate.of(2026, 12, 2));
		return reception;
	}

	private static TransferReceptionLine line(TransferReception reception, String lineId, int lineNo) {
		TransferReceptionLine line = new TransferReceptionLine();
		line.setReception(reception);
		line.setBcLineId(lineId);
		line.setLineNo(lineNo);
		line.setItemNo("IT-" + lineNo);
		line.setVariantCode("");
		line.setDescription("Crème hydratante — كريم");
		line.setUnitOfMeasureCode("PCS");
		line.setQtyInTransit(new BigDecimal("2.500"));
		return line;
	}

	@Test
	@DisplayName("A new reception and a new line: IN_PROGRESS, counted 0, the rest empty; accents and Arabic kept")
	void defaults() {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			TransferReception reception = reception("TR-0001");
			session.persist(reception);
			TransferReceptionLine line = line(reception, "L-1", 10000);
			session.persist(line);
			session.flush();
			session.clear();
			TransferReception read = session.get(TransferReception.class, reception.getId());
			assertEquals(TransferReceptionStatus.IN_PROGRESS, read.getStatus());
			assertNull(read.getPostingDate());
			assertNull(read.getValidatedBy());
			assertNull(read.getBcReceiptNo());
			assertNull(read.getCompletelyReceived());
			assertNull(read.getVerifiedByReading());
			assertNull(read.getLastError());
			assertNull(read.getLastErrorCode());
			assertEquals("Entrepôt central — المستودع", read.getTransferFromName(), "nvarchar");
			TransferReceptionLine readLine = session.get(TransferReceptionLine.class, line.getId());
			assertEquals(0, BigDecimal.ZERO.compareTo(readLine.getQtyCounted()));
			assertEquals(0, new BigDecimal("2.5").compareTo(readLine.getQtyInTransit()), "3 decimals kept");
			assertNull(readLine.getItemId(), "not in the local catalogue");
			assertNull(readLine.getBcQtyReceivedBefore());
			assertEquals("", readLine.getVariantCode());
			assertEquals("Crème hydratante — كريم", readLine.getDescription());
			assertEquals(reception.getId(), readLine.getReception().getId());
			session.getTransaction().rollback();
		}
	}

	@Test
	@DisplayName("One row per reception and ERP line: the same line twice in a reception is refused, in another reception"
			+ " it is allowed; a line needs its reception")
	void oneRowPerErpLine() {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			TransferReception first = reception("TR-0002");
			TransferReception second = reception("TR-0002"); // cancelled, then opened again: a new reception
			session.persist(first);
			session.persist(second);
			session.persist(line(first, "L-1", 10000));
			session.persist(line(second, "L-1", 10000));
			// IDENTITY: the insert runs at persist
			assertThrows(PersistenceException.class, () -> session.persist(line(first, "L-1", 20000)));
			session.getTransaction().rollback();
		}
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			assertThrows(PersistenceException.class, () -> session.persist(line(null, "ORPHAN", 10000)));
			session.getTransaction().rollback();
		}
	}

	@Test
	@DisplayName("The repositories: the open reception of a transfer by store location, number and status; the lines of a"
			+ " reception in the ERP's order")
	void repositories() {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			JpaRepositoryFactory factory = new JpaRepositoryFactory(session);
			TransferReceptionRepository receptions = factory.getRepository(TransferReceptionRepository.class);
			TransferReceptionLineRepository lines = factory.getRepository(TransferReceptionLineRepository.class);
			TransferReception cancelled = reception("TR-0003");
			cancelled.setStatus(TransferReceptionStatus.CANCELLED);
			receptions.save(cancelled);
			TransferReception open = receptions.save(reception("TR-0003"));
			open.setStatus(TransferReceptionStatus.TO_VERIFY);
			receptions.save(open);
			lines.save(line(open, "L-3", 30000));
			lines.save(line(open, "L-1", 10000));
			lines.save(line(open, "L-2", 20000));
			lines.save(line(cancelled, "L-1", 10000));
			session.flush();

			List<TransferReceptionStatus> openStatuses = Arrays.asList(TransferReceptionStatus.IN_PROGRESS,
					TransferReceptionStatus.TO_VERIFY);
			assertEquals(open.getId(), receptions
					.findFirstByTransferToCodeAndTransferNoAndStatusIn("GREMDA", "TR-0003", openStatuses).get().getId());
			assertFalse(receptions.findFirstByTransferToCodeAndTransferNoAndStatusIn("OTHER", "TR-0003", openStatuses)
					.isPresent(), "another location");
			assertFalse(receptions.findFirstByTransferToCodeAndTransferNoAndStatusIn("GREMDA", "TR-9999", openStatuses)
					.isPresent());
			List<String> order = new ArrayList<>();
			lines.findByReception_IdOrderByLineNoAscIdAsc(open.getId()).forEach(l -> order.add(l.getBcLineId()));
			assertEquals(Arrays.asList("L-1", "L-2", "L-3"), order);
			session.getTransaction().rollback();
		}
	}
}
