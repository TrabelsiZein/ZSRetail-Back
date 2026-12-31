package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionRecognition;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardBatchInsert;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.link.dto.ConventionCardCopyDTO;
import com.digithink.zsretail.core.link.dto.ConventionCopyDTO;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.6.0, conventions step 6, part D2: the store's ConventionDownHandler over the real repositories and their JPQL
 * (Hibernate over an in-memory H2 database with core's entities and hol_down_record, no Spring context), the real
 * DownRecordLog; the new cards inserted with ConventionCardBatchInsert's statement on the session's connection, as the
 * JDBC batch does. One test per rule of the part; which stores have the handler: the installation beans record
 * (network-tests: only the shapes whose promotions are the head office's).
 */
class ConventionDownHandlerTest {

	private static SessionFactory sessions;

	private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());

	private Session session;
	private ConventionRepository conventions;
	private ConventionCardRepository cards;
	private DownRecordRepository recordRepository;
	private ConventionDownHandler handler;
	/** Every batch of new cards, its size. */
	private final List<Integer> batches = new CopyOnWriteArrayList<>();
	/** Breaks the next page's write once (a database refusal): the handler then saves record by record. */
	private boolean refuseNextPage;

	private static synchronized SessionFactory sessions() {
		if (sessions == null) {
			Configuration configuration = new Configuration();
			ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
			scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
			for (String base : new String[] { "com.digithink.zsretail.core.model",
					"com.digithink.zsretail.core.convention.model" }) {
				for (BeanDefinition entity : scan.findCandidateComponents(base)) {
					try {
						configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
					} catch (ClassNotFoundException e) {
						throw new IllegalStateException(e);
					}
				}
			}
			configuration.addAnnotatedClass(DownRecord.class);
			configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
			configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
			sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
					.setProperty("hibernate.connection.url", "jdbc:h2:mem:conventiondown;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
					.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
					.setProperty("hibernate.hbm2ddl.auto", "create").buildSessionFactory();
		}
		return sessions;
	}

	@BeforeEach
	void setUp() {
		session = sessions().openSession();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		conventions = repositories.getRepository(ConventionRepository.class);
		cards = repositories.getRepository(ConventionCardRepository.class);
		recordRepository = repositories.getRepository(DownRecordRepository.class);
		tx(() -> {
			// 3.6.0 (ZEN): the accepted payment methods first (a bulk delete does not cascade to an element collection)
			session.createNativeQuery("delete from convention_payment_method").executeUpdate();
			for (String entity : new String[] { "DownRecord", "SalesHeader", "ConventionCard", "Convention" }) {
				session.createQuery("delete from " + entity).executeUpdate();
			}
			return null;
		});
		handler = new ConventionDownHandler(conventions, cards, new DownRecordLog(recordRepository), transactions(),
				this::insert);
	}

	@AfterEach
	void close() {
		session.close();
	}

	// ─── The tests ───────────────────────────────────────────────

	@Test
	@DisplayName("CONV: created by code, from the head office, every field; updated on the same row; its card counter never touched")
	void conventionCreatedAndUpdated() {
		DownApplyResult first = handler.apply(Collections.singletonList(convention("MIN", "Ministère")), none());
		assertEquals(1, first.getApplied());
		Convention min = byCode("MIN");
		assertEquals(RecordOrigin.HEAD_OFFICE, min.getOrigin());
		assertEquals("Ministère", min.getName());
		assertEquals("Ministère de la Santé", min.getOrganisation());
		assertEquals(LocalDate.of(2026, 12, 1), min.getStartDate());
		assertEquals(ConventionStatus.ACTIVE, min.getStatus());
		assertEquals(Integer.valueOf(2), min.getMaxUsesPerDay());
		assertEquals(Double.valueOf(300.0), min.getMaxAmountPerMonth());
		assertEquals(Long.valueOf(0), min.getLastCardSeq());
		assertEquals("HEAD_OFFICE", min.getCreatedBy());

		tx(() -> session.createQuery("update Convention c set c.lastCardSeq = 7").executeUpdate());
		ObjectNode edited = convention("MIN", "Ministère de la Santé publique");
		edited.put("status", "SUSPENDED");
		edited.put("maxUsesPerDay", 3);
		DownApplyResult second = handler.apply(Collections.singletonList(edited), none());
		assertEquals(1, second.getApplied());
		Convention after = byCode("MIN");
		assertEquals(min.getId(), after.getId(), "the same row");
		assertEquals("Ministère de la Santé publique", after.getName());
		assertEquals(ConventionStatus.SUSPENDED, after.getStatus());
		assertEquals(Integer.valueOf(3), after.getMaxUsesPerDay());
		assertEquals(Long.valueOf(7), after.getLastCardSeq(), "the store's card counter never touched");
	}

	@Test
	@DisplayName("3.13.1: a convention whose code has 30 characters is applied, never refused for its length")
	void longCode() {
		String code = "MINISTERE-DE-LA-SANTE-PUBLIQUE";
		assertEquals(30, code.length());
		assertEquals(1, handler.apply(Collections.singletonList(convention(code, "Ministère")), none()).getApplied());
		assertEquals("Ministère", byCode(code).getName());
	}

	@Test
	@DisplayName("3.6.0 (ZEN): the accepted payment methods come with the copy (a code unknown here kept), change, and empty again")
	void acceptedPaymentMethods() {
		DownApplyResult first = handler.apply(Collections.singletonList(convention("MIN", "Ministère")), none());
		assertEquals(1, first.getApplied());
		assertTrue(codesOf("MIN").isEmpty(), "a copy without the list (or of before): every method");

		ObjectNode listed = convention("MIN", "Ministère");
		listed.putArray("acceptedPaymentMethodCodes").add("TPE").add("CODE-INCONNU-ICI");
		assertEquals(1, handler.apply(Collections.singletonList(listed), none()).getApplied());
		assertEquals(Arrays.asList("CODE-INCONNU-ICI", "TPE"), codesOf("MIN"), "kept as received, the unknown code too");
		Long minId = byCode("MIN").getId();
		assertEquals(Arrays.asList("CODE-INCONNU-ICI", "TPE"),
				tx(() -> conventions.findAcceptedPaymentMethodCodes(minId)).stream().sorted()
						.collect(java.util.stream.Collectors.toList()), "the query the till and the sale read");

		DownApplyResult again = handler.apply(Collections.singletonList(listed), none());
		assertEquals(0, again.getApplied(), "the same copy again writes nothing");
		assertEquals(1, again.getUnchanged());
		assertEquals(Arrays.asList("CODE-INCONNU-ICI", "TPE"), codesOf("MIN"));

		ObjectNode changed = convention("MIN", "Ministère");
		changed.putArray("acceptedPaymentMethodCodes").add("ESP");
		handler.apply(Collections.singletonList(changed), none());
		assertEquals(Collections.singletonList("ESP"), codesOf("MIN"));

		handler.apply(Collections.singletonList(convention("MIN", "Ministère")), none());
		assertTrue(codesOf("MIN").isEmpty(), "emptied at the head office: every method again");
	}

	private List<String> codesOf(String code) {
		// the codes are read eagerly with the convention (byCode's transaction)
		return com.digithink.zsretail.core.convention.ConventionPaymentMethods
				.sorted(byCode(code).getAcceptedPaymentMethodCodes());
	}

	@Test
	@DisplayName("CARD: created under its convention, then updated (status, holder name, employee number); the phone and exported_at never written")
	void cardCreatedAndUpdated() {
		ObjectNode withPhone = card("MIN-00002", "MIN", "BLOCKED", "Ali", "E-2");
		withPhone.put("holderPhone", "22333444"); // a field the copy never carries: ignored
		withPhone.put("exportedAt", "2026-12-01T10:00:00");
		handler.apply(Arrays.asList(convention("MIN", "M"), card("MIN-00001", "MIN", "ACTIVE", null, null), withPhone),
				none());
		ConventionCard one = cardOf("MIN-00001");
		ConventionCard two = cardOf("MIN-00002");
		assertEquals("MIN", one.getConvention().getCode());
		assertEquals(ConventionCardStatus.ACTIVE, one.getStatus());
		assertEquals(ConventionCardStatus.BLOCKED, two.getStatus());
		assertEquals("Ali", two.getHolderName());
		assertEquals("E-2", two.getHolderEmployeeNo());
		assertNull(two.getHolderPhone(), "the phone never written");
		assertNull(two.getExportedAt(), "exported_at never written");

		LocalDateTime exported = LocalDateTime.of(2026, 11, 30, 9, 0);
		tx(() -> session.createQuery("update ConventionCard c set c.holderPhone = '99', c.exportedAt = :at")
				.setParameter("at", exported).executeUpdate());
		handler.apply(Collections.singletonList(card("MIN-00002", "MIN", "ACTIVE", "Ali Ben", "E-20")), none());
		ConventionCard after = cardOf("MIN-00002");
		assertEquals(two.getId(), after.getId(), "the same row");
		assertEquals(ConventionCardStatus.ACTIVE, after.getStatus());
		assertEquals("Ali Ben", after.getHolderName());
		assertEquals("E-20", after.getHolderEmployeeNo());
		assertEquals("99", after.getHolderPhone(), "a phone already there is left as it is");
		assertEquals(exported, after.getExportedAt());
	}

	@Test
	@DisplayName("A card before its convention waits (not an error) and is applied by the same cycle's retry once the convention came")
	void cardWaitsForItsConvention() {
		DownApplyResult first = handler.apply(Collections.singletonList(card("POS-00001", "POSTE", "ACTIVE", null, null)),
				none());
		assertEquals(1, first.getWaiting());
		assertEquals(0, first.getErrors());
		assertNull(cardOf("POS-00001"));
		DownRecord waiting = row("CARD:POS-00001");
		assertEquals(DownRecordStatus.WAITING, waiting.getStatus());
		assertEquals("not in this store: convention POSTE", waiting.getReason());

		handler.apply(Collections.singletonList(convention("POSTE", "La Poste")), none()); // a later page
		DownApplyResult retried = handler.retry();
		assertEquals(1, retried.getApplied());
		assertEquals("POSTE", cardOf("POS-00001").getConvention().getCode());
		assertEquals(DownRecordStatus.APPLIED, row("CARD:POS-00001").getStatus());
		assertEquals(0, handler.retry().getApplied() + handler.retry().getWaiting(), "nothing left to retry");
	}

	@Test
	@DisplayName("Clash: a convention code or a card number of a local one is an ERROR on that record, the local row untouched, the page goes on")
	void clashes() {
		Convention local = localConvention("LOC", ConventionStatus.ACTIVE);
		localCard(local, "LOC-00001");
		DownApplyResult result = handler.apply(Arrays.asList(convention("LOC", "Head office's"), convention("MIN", "M"),
				card("LOC-00001", "MIN", "ACTIVE", "X", null), card("MIN-00001", "MIN", "ACTIVE", null, null)), none());
		assertEquals(2, result.getErrors());
		assertEquals(2, result.getApplied());
		assertEquals(DownRecordStatus.ERROR, row("CONV:LOC").getStatus());
		assertEquals(ConventionDownHandler.CODE_CLASH, row("CONV:LOC").getReason());
		assertEquals(ConventionDownHandler.CARD_CLASH, row("CARD:LOC-00001").getReason());
		Convention kept = byCode("LOC");
		assertEquals(RecordOrigin.LOCAL, kept.getOrigin());
		assertEquals("Local LOC", kept.getName());
		ConventionCard keptCard = cardOf("LOC-00001");
		assertEquals("LOC", keptCard.getConvention().getCode());
		assertNull(keptCard.getHolderName());
		assertNotNull(cardOf("MIN-00001"), "the rest of the page applied");
	}

	@Test
	@DisplayName("The local conventions still active are suspended before each pull, kept with their cards; the head office's untouched")
	void localSuspended() {
		Convention active = localConvention("LOC", ConventionStatus.ACTIVE);
		localCard(active, "LOC-00001");
		localConvention("OLD", ConventionStatus.SUSPENDED);
		handler.apply(Collections.singletonList(convention("MIN", "M")), none());

		assertEquals(1, handler.deactivateLocal());
		assertEquals(ConventionStatus.SUSPENDED, byCode("LOC").getStatus());
		assertNotNull(cardOf("LOC-00001"), "its cards kept");
		assertEquals(ConventionStatus.ACTIVE, byCode("MIN").getStatus());
		assertEquals(0, handler.deactivateLocal(), "the next cycle: nothing more");
	}

	@Test
	@DisplayName("Removed at the head office: deleted when nothing of this store uses it, suspended when a ticket or a card does")
	void removed() {
		handler.apply(Arrays.asList(convention("FREE", "F"), convention("SOLD", "S"), convention("CARDS", "C"),
				card("CARDS-00001", "CARDS", "ACTIVE", null, null)), none());
		Long sold = byCode("SOLD").getId();
		tx(() -> {
			SalesHeader ticket = new SalesHeader();
			ticket.setSalesNumber("STORE-D261201001");
			ticket.setConventionId(sold); // a ticket of this convention
			session.persist(ticket);
			return null;
		});

		DownApplyResult result = handler.apply(Collections.emptyList(),
				Arrays.asList("CONV:FREE", "CONV:SOLD", "CONV:CARDS", "CONV:UNKNOWN"));
		assertEquals(3, result.getRemoved());
		assertNull(byCode("FREE"), "never used: deleted");
		assertEquals(ConventionStatus.SUSPENDED, byCode("SOLD").getStatus());
		assertEquals(ConventionStatus.SUSPENDED, byCode("CARDS").getStatus());
		assertNull(row("CONV:FREE"), "its tracking row deleted");

		localConvention("LOC", ConventionStatus.ACTIVE);
		handler.apply(Collections.emptyList(), Collections.singletonList("CONV:LOC"));
		assertEquals(ConventionStatus.ACTIVE, byCode("LOC").getStatus(), "a local convention of that code: nothing");
	}

	@Test
	@DisplayName("A card code answered as removed (never sent today) blocks the head office's card")
	void removedCardBlocked() {
		handler.apply(Arrays.asList(convention("MIN", "M"), card("MIN-00001", "MIN", "ACTIVE", null, null)), none());
		handler.apply(Collections.emptyList(), Collections.singletonList("CARD:MIN-00001"));
		assertEquals(ConventionCardStatus.BLOCKED, cardOf("MIN-00001").getStatus());
	}

	@Test
	@DisplayName("A page of 500 cards in one transaction: one batch of new cards, one read each; the same page twice changes nothing")
	void pageOf500InBulkAndTwiceUnchanged() {
		List<JsonNode> page = new ArrayList<>();
		page.add(convention("MIN", "M"));
		for (int i = 1; i <= 499; i++) {
			page.add(card(String.format("MIN-%05d", i), "MIN", "ACTIVE", null, null));
		}
		DownApplyResult first = handler.apply(page, none());
		assertEquals(500, first.getApplied());
		assertEquals(Collections.singletonList(499), batches, "the new cards in one batch");
		assertEquals(499L, count("ConventionCard"));
		assertEquals(500L, count("DownRecord"), "a tracking row each");
		LocalDateTime trackedAt = row("CARD:MIN-00007").getReceivedAt();

		DownApplyResult again = handler.apply(page, none());
		assertEquals(0, again.getApplied());
		assertEquals(500, again.getUnchanged());
		assertEquals(Collections.singletonList(499), batches, "nothing inserted again");
		assertEquals(499L, count("ConventionCard"));
		assertEquals(500L, count("DownRecord"));
		assertEquals(trackedAt, row("CARD:MIN-00007").getReceivedAt(), "the tracking row not written again");
		assertEquals(ConventionDownHandler.PAGE_SIZE, handler.pageSize());
	}

	@Test
	@DisplayName("A page the database refuses is saved record by record: the good records applied, the bad one an ERROR")
	void pageRefusedSavedOneByOne() {
		handler.apply(Collections.singletonList(convention("MIN", "M")), none());
		refuseNextPage = true;
		DownApplyResult result = handler.apply(Arrays.asList(card("MIN-00001", "MIN", "ACTIVE", null, null),
				card("MIN-00002", "MIN", "ACTIVE", null, null)), none());
		assertEquals(2, result.getApplied());
		assertNotNull(cardOf("MIN-00001"));
		assertNotNull(cardOf("MIN-00002"));
	}

	@Test
	@DisplayName("No event: the handler has no event log at all (the copies received are not admin gestures)")
	void noEvent() {
		for (java.lang.reflect.Field field : ConventionDownHandler.class.getDeclaredFields()) {
			assertFalse(field.getType().getName().contains("eventlog"), field.getName());
		}
		assertTrue(Arrays.stream(ConventionDownHandler.class.getConstructors()).flatMap(c -> Arrays.stream(
				c.getParameterTypes())).noneMatch(type -> type.getName().contains("eventlog")));
	}

	// ─── Helpers ─────────────────────────────────────────────────

	private static List<String> none() {
		return Collections.emptyList();
	}

	private static ObjectNode convention(String code, String name) {
		ConventionCopyDTO copy = new ConventionCopyDTO();
		copy.setCode(code);
		copy.setName(name);
		copy.setOrganisation("Ministère de la Santé");
		copy.setStartDate(LocalDate.of(2026, 12, 1));
		copy.setStatus(ConventionStatus.ACTIVE);
		copy.setRecognition(ConventionRecognition.CARDS);
		copy.setMaxUsesPerDay(2);
		copy.setMaxAmountPerMonth(300.0);
		copy.setCardDigits(5);
		return JSON.valueToTree(copy);
	}

	private static ObjectNode card(String number, String conventionCode, String status, String name, String employeeNo) {
		return JSON.valueToTree(new ConventionCardCopyDTO(number, conventionCode, ConventionCardStatus.valueOf(status),
				name, employeeNo));
	}

	private Convention localConvention(String code, ConventionStatus status) {
		return tx(() -> {
			Convention c = new Convention();
			c.setCode(code);
			c.setName("Local " + code);
			c.setOrganisation("Org");
			c.setStartDate(LocalDate.of(2026, 1, 1));
			c.setStatus(status);
			c.setOrigin(RecordOrigin.LOCAL);
			session.persist(c);
			return c;
		});
	}

	private void localCard(Convention convention, String number) {
		tx(() -> {
			ConventionCard card = new ConventionCard();
			card.setConvention(session.get(Convention.class, convention.getId()));
			card.setCardNumber(number);
			session.persist(card);
			return null;
		});
	}

	private Convention byCode(String code) {
		return tx(() -> conventions.findByCode(code).orElse(null));
	}

	private ConventionCard cardOf(String number) {
		return tx(() -> cards.findWithConventionByCardNumber(number).orElse(null));
	}

	private DownRecord row(String code) {
		return tx(() -> recordRepository.findByDomainAndRecordCode(DataDomain.CONVENTIONS, code).orElse(null));
	}

	private long count(String entity) {
		return tx(() -> (Long) session.createQuery("select count(e) from " + entity + " e").uniqueResult());
	}

	/** ConventionCardBatchInsert's statement in one JDBC batch on the session's connection (its transaction). */
	private void insert(List<ConventionDownHandler.ReceivedCard> list, LocalDateTime at) {
		if (refuseNextPage && list.size() > 1) {
			refuseNextPage = false;
			throw new IllegalStateException("the database refused the page");
		}
		batches.add(list.size());
		session.doWork(connection -> {
			try (PreparedStatement ps = connection.prepareStatement(ConventionCardBatchInsert.SQL)) {
				for (ConventionDownHandler.ReceivedCard row : list) {
					ConventionCardBatchInsert.bind(ps, row.conventionId, row.card, "HEAD_OFFICE", at, row.status);
					ps.addBatch();
				}
				ps.executeBatch();
			}
		});
	}

	private <T> T tx(Supplier<T> work) {
		session.beginTransaction();
		try {
			T result = work.get();
			session.getTransaction().commit();
			return result;
		} catch (RuntimeException e) {
			session.getTransaction().rollback();
			throw e;
		} finally {
			session.clear();
		}
	}

	/** The handler's transactions opened, counted. */
	private int transactionsOpened;

	/** The handler's transactions: one session transaction each, as TransactionTemplate. */
	private TransactionOperations transactions() {
		return new TransactionOperations() {
			@Override
			public <T> T execute(TransactionCallback<T> action) throws TransactionException {
				transactionsOpened++;
				return tx(() -> action.doInTransaction(null));
			}
		};
	}

	@Test
	@DisplayName("D3: the heartbeat's pull with nothing new: the empty page opens no transaction, writes nothing; the"
			+ " retry one read; the local check one read")
	void emptyPageIsCheap() {
		handler.apply(Collections.singletonList(convention("MIN", "M")), none());
		long rows = count("DownRecord");
		transactionsOpened = 0;
		DownApplyResult empty = handler.apply(Collections.emptyList(), none());
		assertEquals(0, transactionsOpened, "an empty page: no transaction at all");
		assertTrue(empty.isEmpty());
		handler.retry();
		assertEquals(1, transactionsOpened, "the retry: one read of the rows waiting or in error");
		handler.deactivateLocal();
		assertEquals(2, transactionsOpened, "the local conventions: one read");
		assertEquals(rows, count("DownRecord"));
	}
}
