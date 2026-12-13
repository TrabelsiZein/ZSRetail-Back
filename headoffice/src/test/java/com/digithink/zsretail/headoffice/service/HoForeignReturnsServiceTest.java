package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.link.dto.ForeignTicketDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.ReturnLineCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketLineCopyDTO;
import com.digithink.zsretail.headoffice.controller.HeadOfficeForeignReturnsAPI;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.7.0, exchange step 2, part 2b: the head office's two live calls of the exchanges between stores, over H2 (MSSQLServer
 * mode, Hibernate, no Spring context) with the real repositories, their JPQL and the ticket row's lock, and the real
 * SalesCopyReceiver (the push's upsert). Store D sells, B and C take part and return D's tickets, E does not take part.
 * D's ticket D261213001: line 1 item A x2, line 2 item B x1, line 3 item A x1 (the same item on two lines).
 */
class HoForeignReturnsServiceTest {

	private static final String NUMBER = "D261213001";
	private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 13, 10, 0);

	private static SessionFactory sessions;

	private Session session;
	private HoForeignReturnsService service;
	private SalesCopyReceiver receiver;
	private Store b;
	private Store c;
	private Store d;
	private Store e;

	@BeforeAll
	static void database() {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(javax.persistence.Entity.class));
		for (String base : new String[] { "com.digithink.zsretail.core.model", "com.digithink.zsretail.core.convention.model",
				"com.digithink.zsretail.headoffice.model" }) {
			for (BeanDefinition entity : scan.findCandidateComponents(base)) {
				try {
					configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
				} catch (ClassNotFoundException missing) {
					throw new IllegalStateException(missing);
				}
			}
		}
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url",
						"jdbc:h2:mem:hoforeignreturns;DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=20000")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	/** The service and the receiver over one session's repositories (its transactions are the test's). */
	private static HoForeignReturnsService service(Session session) {
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		return new HoForeignReturnsService(repositories.getRepository(HoTicketRepository.class),
				repositories.getRepository(HoReturnRepository.class), repositories.getRepository(StoreRepository.class),
				receiver(repositories));
	}

	private static SalesCopyReceiver receiver(JpaRepositoryFactory repositories) {
		return new SalesCopyReceiver(repositories.getRepository(HoTicketRepository.class),
				repositories.getRepository(HoReturnRepository.class), repositories.getRepository(HoSessionRepository.class),
				repositories.getRepository(StoreRepository.class), TransactionOperations.withoutTransaction());
	}

	@BeforeEach
	void setUp() {
		session = sessions.openSession();
		service = service(session);
		receiver = receiver(new JpaRepositoryFactory(session));
		tx(() -> {
			for (String entity : new String[] { "HoLoyaltyMovement", "LoyaltyMember", "HoReturnLine", "HoReturn",
					"HoTicketLine", "HoTicketPayment", "HoTicket",
					"Store" }) {
				session.createQuery("delete from " + entity).executeUpdate();
			}
			return null;
		});
		b = store("STORE-B", true);
		c = store("STORE-C", true);
		d = store("STORE-D", true);
		e = store("STORE-E", false);
		ticket(d, NUMBER, line("A", 2), line("B", 1), line("A", 1));
	}

	@AfterEach
	void tearDown() {
		session.close();
	}

	private <T> T tx(Supplier<T> work) {
		session.beginTransaction();
		try {
			T result = work.get();
			session.getTransaction().commit();
			return result;
		} catch (RuntimeException failure) {
			if (session.getTransaction().isActive()) {
				session.getTransaction().rollback();
			}
			throw failure;
		} finally {
			session.clear();
		}
	}

	private Store store(String code, boolean takesPart) {
		return tx(() -> {
			Store store = new Store();
			store.setCode(code);
			store.setName("Magasin " + code.substring(6));
			store.setApiKeyHash("hash-" + code);
			store.setForeignReturns(takesPart);
			session.persist(store);
			return store;
		});
	}

	private static TicketLineCopyDTO line(String item, int quantity) {
		TicketLineCopyDTO line = new TicketLineCopyDTO();
		line.setItemCode(item);
		line.setItemName("Article " + item);
		line.setQuantity(BigDecimal.valueOf(quantity));
		line.setUnitPriceIncludingVat(10.0);
		line.setLineTotalIncludingVat(10.0 * quantity);
		return line;
	}

	/** A ticket copy pushed by its store (the receiver's upsert), its lines numbered 1, 2, 3. */
	private void ticket(Store store, String number, TicketLineCopyDTO... lines) {
		TicketCopyDTO copy = new TicketCopyDTO();
		copy.setSalesNumber(number);
		copy.setSalesDate(AT);
		copy.setCompletedDate(AT);
		copy.setStatus("COMPLETED");
		copy.setTotalAmount(40.0);
		for (int i = 0; i < lines.length; i++) {
			lines[i].setLineNo(i + 1);
			copy.getLines().add(lines[i]);
		}
		tx(() -> receiver.receiveTickets(store, Collections.singletonList(copy)));
	}

	/** A return copy of D's ticket; each line [item, quantity, originalLineNo or null]. */
	private static ReturnCopyDTO returned(String number, String originalStoreCode, Object[]... lines) {
		ReturnCopyDTO copy = new ReturnCopyDTO();
		copy.setReturnNumber(number);
		copy.setReturnDate(AT.plusHours(1));
		copy.setStatus("COMPLETED");
		copy.setOriginalSalesNumber(NUMBER);
		copy.setOriginalStoreCode(originalStoreCode);
		for (Object[] l : lines) {
			ReturnLineCopyDTO line = new ReturnLineCopyDTO();
			line.setItemCode((String) l[0]);
			line.setQuantity(BigDecimal.valueOf((Integer) l[1]));
			line.setOriginalLineNo((Integer) l[2]);
			copy.getLines().add(line);
		}
		return copy;
	}

	private static Object[] l(String item, int quantity, Integer originalLineNo) {
		return new Object[] { item, quantity, originalLineNo };
	}

	private ForeignTicketDTO ask(Store asking, String number) {
		return tx(() -> service.ticket(asking, number));
	}

	private ForeignReturnRefusal refused(Supplier<?> call) {
		return assertThrows(ForeignReturnRefusal.class, () -> tx(call));
	}

	/** "lineNo:returned/remaining" for each line. */
	private static String left(ForeignTicketDTO ticket) {
		return ticket.getLines().stream()
				.map(l -> l.getLineNo() + ":" + l.getReturnedQuantity().toPlainString() + "/"
						+ l.getRemainingQuantity().toPlainString())
				.collect(Collectors.joining(" "));
	}

	private long returnRows() {
		return tx(() -> (Long) session.createQuery("select count(r) from HoReturn r").getSingleResult());
	}

	// ─── Call 1: GET /ho/tickets/{number} ────────────────────────────

	@Test
	@DisplayName("The ticket, its store and lines, nothing returned yet; no convention card, no loyalty card")
	void ticketFound() {
		ForeignTicketDTO ticket = ask(b, NUMBER);
		assertEquals("STORE-D", ticket.getStoreCode());
		assertEquals("Magasin D", ticket.getStoreName());
		assertEquals("COMPLETED", ticket.getStatus());
		assertEquals("1:0/2 2:0/1 3:0/1", left(ticket));
		assertEquals("A", ticket.getLines().get(0).getItemCode());
		assertFalse(ticket.isWithConventionCard());
		assertFalse(ticket.isWithLoyaltyCard());
		assertEquals("1:0/2 2:0/1 3:0/1", left(ask(b, "  " + NUMBER + " ")), "the number trimmed");
	}

	@Test
	@DisplayName("Every store's returns counted: D's own (by line), C's of D's ticket; a cancelled return and another store's"
			+ " ticket with the same number left out")
	void returnedEveryStore() {
		tx(() -> receiver.receiveReturns(d, Collections.singletonList(returned("RET-D-1", null, l("A", 1, 1)))));
		tx(() -> service.liveReturn(c, returned("RET-C-1", "STORE-D", l("B", 1, 2))));
		ReturnCopyDTO cancelled = returned("RET-D-2", null, l("A", 1, 3));
		cancelled.setStatus("CANCELLED");
		tx(() -> receiver.receiveReturns(d, Collections.singletonList(cancelled)));
		// E's own return of an E ticket numbered alike would never count on D's (store and original store differ)
		tx(() -> receiver.receiveReturns(e, Collections.singletonList(returned("RET-E-1", null, l("A", 2, 1)))));
		assertEquals("1:1/1 2:1/0 3:0/1", left(ask(b, NUMBER)));
	}

	@Test
	@DisplayName("An old return without line numbers is matched by its item code: its lines in order, each up to its"
			+ " quantity (the weak case: A on lines 1 and 3)")
	void oldReturnsByItem() {
		tx(() -> receiver.receiveReturns(d, Collections.singletonList(returned("RET-D-1", null, l("A", 3, null)))));
		assertEquals("1:2/0 2:0/1 3:1/0", left(ask(b, NUMBER)));
	}

	@Test
	@DisplayName("Convention card and loyalty card said")
	void cardsSaid() {
		TicketCopyDTO copy = new TicketCopyDTO();
		copy.setSalesNumber("D261213002");
		copy.setSalesDate(AT);
		copy.setStatus("COMPLETED");
		copy.setConventionCode("SANTE");
		copy.setConventionCardNumber("SANTE-00001");
		copy.setLoyaltyCardNumber("LYL-D-000001");
		tx(() -> receiver.receiveTickets(d, Collections.singletonList(copy)));
		ForeignTicketDTO ticket = ask(b, "D261213002");
		assertTrue(ticket.isWithConventionCard());
		assertTrue(ticket.isWithLoyaltyCard());
	}

	@Test
	@DisplayName("Refused: the asking store not taking part (403), not known (404), ambiguous (409, the stores named, none"
			+ " picked), the selling store not taking part (403)")
	void ticketRefusals() {
		ForeignReturnRefusal off = refused(() -> service.ticket(e, NUMBER));
		assertEquals(403, off.getStatus());
		assertEquals(HoForeignReturnsService.STORE_OFF, off.getCode());

		ForeignReturnRefusal unknown = refused(() -> service.ticket(b, "D261213999"));
		assertEquals(404, unknown.getStatus());
		assertEquals(HoForeignReturnsService.TICKET_UNKNOWN, unknown.getCode());
		assertEquals(HoForeignReturnsService.TICKET_UNKNOWN, refused(() -> service.ticket(b, " ")).getCode());

		ticket(c, NUMBER, line("Z", 1)); // C prints the same number
		ForeignReturnRefusal ambiguous = refused(() -> service.ticket(b, NUMBER));
		assertEquals(409, ambiguous.getStatus());
		assertEquals(HoForeignReturnsService.TICKET_AMBIGUOUS, ambiguous.getCode());
		assertEquals(Arrays.asList("STORE-C", "STORE-D"), ambiguous.getParams().get("stores"));

		ticket(e, "E261213001", line("A", 1));
		ForeignReturnRefusal sellingOff = refused(() -> service.ticket(b, "E261213001"));
		assertEquals(403, sellingOff.getStatus());
		assertEquals(HoForeignReturnsService.TICKET_STORE_OFF, sellingOff.getCode());
		assertEquals("STORE-E", sellingOff.getParams().get("storeCode"));
	}

	// ─── Call 2: POST /ho/returns/live ───────────────────────────────

	@Test
	@DisplayName("A live return saved by the push's upsert; sent again, nothing changes (one row, the same counts)")
	void liveReturnRepeated() {
		ReturnCopyDTO copy = returned("RET-B-1", "STORE-D", l("A", 2, 1));
		assertTrue(tx(() -> service.liveReturn(b, copy)).isAccepted());
		assertEquals("1:2/0 2:0/1 3:0/1", left(ask(c, NUMBER)));
		assertTrue(tx(() -> service.liveReturn(b, copy)).isAccepted(), "the repeat is not counted against itself");
		assertEquals(1, returnRows());
		assertEquals("1:2/0 2:0/1 3:0/1", left(ask(c, NUMBER)));
		HoReturn row = tx(() -> (HoReturn) session.createQuery("select r from HoReturn r join fetch r.lines").getSingleResult());
		assertEquals("STORE-D", row.getOriginalStoreCode());
		assertEquals(Integer.valueOf(1), row.getLines().get(0).getOriginalLineNo());
	}

	@Test
	@DisplayName("A third store: B gave back all of D's ticket; C loading it reads B's returns (nothing left), and its"
			+ " return of any line is refused 409 naming B, nothing saved")
	void thirdStoreSeesReturns() {
		assertTrue(tx(() -> service.liveReturn(b, returned("RET-B-1", "STORE-D", l("A", 2, 1), l("B", 1, 2),
				l("A", 1, 3)))).isAccepted());
		ForeignTicketDTO seenByC = ask(c, NUMBER);
		assertEquals("1:2/0 2:1/0 3:1/0", left(seenByC), "returned / remaining of each line, from the head office");
		for (int lineNo = 1; lineNo <= 3; lineNo++) {
			String item = lineNo == 2 ? "B" : "A";
			int line = lineNo;
			ForeignReturnRefusal over = refused(
					() -> service.liveReturn(c, returned("RET-C-" + line, "STORE-D", l(item, 1, line))));
			assertEquals(409, over.getStatus());
			assertEquals(HoForeignReturnsService.RETURN_OVER, over.getCode());
			assertEquals(new BigDecimal("0"), over.getParams().get("remaining"));
			assertEquals("Magasin B (STORE-B)", over.getParams().get("stores"));
		}
		assertEquals(1, returnRows(), "only B's return");
		assertEquals("1:2/0 2:1/0 3:1/0", left(ask(c, NUMBER)), "C's refusals counted nothing");
	}

	@Test
	@DisplayName("The later scheduled push of the same return only updates it (one row, the counts unchanged)")
	void laterPushUpdates() {
		tx(() -> service.liveReturn(b, returned("RET-B-1", "STORE-D", l("A", 1, 1))));
		ReturnCopyDTO pushed = returned("RET-B-1", "STORE-D", l("A", 1, 1));
		pushed.setNotes("poussé à 10:30");
		assertTrue(tx(() -> receiver.receiveReturns(b, Collections.singletonList(pushed))).get(0).isAccepted());
		assertEquals(1, returnRows());
		assertEquals("poussé à 10:30",
				tx(() -> session.createQuery("select r.notes from HoReturn r").getSingleResult()));
		assertEquals("1:1/1 2:0/1 3:0/1", left(ask(c, NUMBER)));
	}

	@Test
	@DisplayName("Over what is left: 409 with the line's figures, nothing saved; another item on the line or a line the"
			+ " ticket does not have: 409; another store's line without its number: 400")
	void liveRefusals() {
		tx(() -> service.liveReturn(c, returned("RET-C-1", "STORE-D", l("A", 1, 1))));
		ForeignReturnRefusal over = refused(() -> service.liveReturn(b, returned("RET-B-1", "STORE-D", l("A", 2, 1))));
		assertEquals(409, over.getStatus());
		assertEquals(HoForeignReturnsService.RETURN_OVER, over.getCode());
		Map<String, Object> params = over.getParams();
		assertEquals(1, params.get("lineNo"));
		assertEquals(new BigDecimal("1"), params.get("remaining"));
		assertEquals(1, returnRows(), "nothing saved");

		assertEquals(HoForeignReturnsService.RETURN_LINE_UNKNOWN,
				refused(() -> service.liveReturn(b, returned("RET-B-2", "STORE-D", l("B", 1, 1)))).getCode());
		assertEquals(HoForeignReturnsService.RETURN_LINE_UNKNOWN,
				refused(() -> service.liveReturn(b, returned("RET-B-3", "STORE-D", l("A", 1, 9)))).getCode());
		ForeignReturnRefusal noLine = refused(() -> service.liveReturn(b, returned("RET-B-4", "STORE-D", l("A", 1, null))));
		assertEquals(400, noLine.getStatus());
		assertEquals(HoForeignReturnsService.RETURN_INVALID, noLine.getCode());
		assertEquals(1, returnRows());
	}

	@Test
	@DisplayName("Not taking part: the asking store (403) or the selling store (403); another store's ticket not at the head"
			+ " office: 404")
	void liveNotTakingPart() {
		assertEquals(HoForeignReturnsService.STORE_OFF,
				refused(() -> service.liveReturn(e, returned("RET-E-1", "STORE-D", l("A", 1, 1)))).getCode());
		ticket(e, "E261213001", line("A", 1));
		ReturnCopyDTO ofE = returned("RET-B-1", "STORE-E", l("A", 1, 1));
		ofE.setOriginalSalesNumber("E261213001");
		assertEquals(HoForeignReturnsService.TICKET_STORE_OFF, refused(() -> service.liveReturn(b, ofE)).getCode());
		ReturnCopyDTO notPushed = returned("RET-B-2", "STORE-D", l("A", 1, 1));
		notPushed.setOriginalSalesNumber("D261213077");
		assertEquals(404, refused(() -> service.liveReturn(b, notPushed)).getStatus());
		assertEquals(0, returnRows());
	}

	@Test
	@DisplayName("The store's own ticket not at the head office yet, sent by its own store: accepted without a check; its"
			+ " own pushed ticket is checked (by item code without positions)")
	void ownTicket() {
		ReturnCopyDTO own = returned("RET-D-9", null, l("A", 5, null));
		own.setOriginalSalesNumber("D261213077"); // not pushed yet
		assertTrue(tx(() -> service.liveReturn(d, own)).isAccepted());
		assertEquals(1, returnRows());
		assertTrue(tx(() -> service.liveReturn(d, returned("RET-D-1", "STORE-D", l("A", 3, null)))).isAccepted(),
				"its own code named: its own ticket, A on lines 1 and 3");
		assertEquals(HoForeignReturnsService.RETURN_OVER,
				refused(() -> service.liveReturn(d, returned("RET-D-2", null, l("A", 1, null)))).getCode());
	}

	// ─── 2d: the selling store protects its own tickets ──────────────

	/** "lineNo:STORE=quantity,..." for each line that some store returned. */
	private static String returnedBy(ForeignTicketDTO ticket) {
		return ticket.getLines().stream().filter(l -> !l.getReturnedBy().isEmpty())
				.map(l -> l.getLineNo() + ":" + l.getReturnedBy().stream()
						.map(r -> r.getStoreCode() + "/" + r.getStoreName() + "=" + r.getQuantity().toPlainString())
						.collect(Collectors.joining(",")))
				.collect(Collectors.joining(" "));
	}

	@Test
	@DisplayName("2d: the ticket's lines say which store returned how much (C and D on line 1, C on line 2)")
	void returnedByStore() {
		tx(() -> service.liveReturn(c, returned("RET-C-1", "STORE-D", l("A", 1, 1), l("B", 1, 2))));
		tx(() -> service.liveReturn(d, returned("RET-D-1", null, l("A", 1, 1))));
		ForeignTicketDTO ticket = ask(d, NUMBER);
		assertEquals("1:2/0 2:1/0 3:0/1", left(ticket));
		assertEquals("1:STORE-C/Magasin C=1,STORE-D/Magasin D=1 2:STORE-C/Magasin C=1", returnedBy(ticket));
		assertEquals(returnedBy(ticket), returnedBy(ask(b, NUMBER)), "the same for another store");
	}

	@Test
	@DisplayName("2d: the selling store's own return over what is left after C's: 409 naming C (\"Magasin C (STORE-C)\"),"
			+ " nothing saved; over its own returns only: no store named")
	void ownOverNamesStores() {
		tx(() -> service.liveReturn(c, returned("RET-C-1", "STORE-D", l("A", 2, 1))));
		ForeignReturnRefusal over = refused(() -> service.liveReturn(d, returned("RET-D-1", null, l("A", 1, 1))));
		assertEquals(409, over.getStatus());
		assertEquals(HoForeignReturnsService.RETURN_OVER, over.getCode());
		assertEquals("Magasin C (STORE-C)", over.getParams().get("stores"));
		assertEquals(1, returnRows(), "nothing saved");

		assertTrue(tx(() -> service.liveReturn(d, returned("RET-D-2", null, l("B", 1, 2)))).isAccepted());
		ForeignReturnRefusal ownOnly = refused(() -> service.liveReturn(d, returned("RET-D-3", null, l("B", 1, 2))));
		assertEquals(HoForeignReturnsService.RETURN_OVER, ownOnly.getCode());
		assertFalse(ownOnly.getParams().containsKey("stores"), ownOnly.getParams().toString());
	}

	@Test
	@DisplayName("2d: a number printed by two stores is each one's own ticket when that store asks; a third store still"
			+ " gets 409 ambiguous")
	void ownTicketWinsAmbiguity() {
		ticket(c, NUMBER, line("Z", 1));
		assertEquals("STORE-D", ask(d, NUMBER).getStoreCode());
		assertEquals("STORE-C", ask(c, NUMBER).getStoreCode());
		assertEquals("Z", ask(c, NUMBER).getLines().get(0).getItemCode());
		assertEquals(HoForeignReturnsService.TICKET_AMBIGUOUS, refused(() -> service.ticket(b, NUMBER)).getCode());
	}

	@Test
	@DisplayName("2d: the label of a store: its name and code, the code alone without a name")
	void storeLabel() {
		Store named = new Store();
		named.setCode("S02");
		named.setName("Boutique Lac");
		assertEquals("Boutique Lac (S02)", HoForeignReturnsService.label(named));
		named.setName(" ");
		assertEquals("S02", HoForeignReturnsService.label(named));
	}

	// ─── 2e: the loyalty of a ticket with a card ─────────────────────

	private static final String CARD_TICKET = "D261213003";

	/** The service with the members and the movements; the card's member in the register. */
	private Long withLoyalty() throws Exception {
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		for (Object[] field : new Object[][] {
				{ "members", repositories.getRepository(com.digithink.zsretail.core.repository.LoyaltyMemberRepository.class) },
				{ "movements", repositories.getRepository(
						com.digithink.zsretail.headoffice.repository.HoLoyaltyMovementRepository.class) } }) {
			java.lang.reflect.Field f = HoForeignReturnsService.class.getDeclaredField((String) field[0]);
			f.setAccessible(true);
			f.set(service, field[1]);
		}
		return tx(() -> {
			com.digithink.zsretail.core.model.LoyaltyMember member = new com.digithink.zsretail.core.model.LoyaltyMember();
			member.setCardNumber("LYL-D-000009");
			member.setFirstName("Amel");
			member.setLastName("Gharbi");
			session.persist(member);
			return member.getId();
		});
	}

	/** D's ticket sold with the card: A x2 (earned), B x1 (a promoted line that earned none); 20 points on 20. */
	private void cardTicket() {
		TicketLineCopyDTO promoted = line("B", 1);
		promoted.setLoyaltyEligible(false);
		TicketCopyDTO copy = new TicketCopyDTO();
		copy.setSalesNumber(CARD_TICKET);
		copy.setSalesDate(AT);
		copy.setStatus("COMPLETED");
		copy.setTotalAmount(30.0);
		copy.setLoyaltyCardNumber("LYL-D-000009");
		copy.setLoyaltyMemberName("Amel Gharbi");
		copy.setLoyaltyPointsEarned(20);
		copy.setLoyaltyPointsRedeemed(0);
		copy.setLoyaltyEarnBase(20.0);
		TicketLineCopyDTO a = line("A", 2);
		a.setLineNo(1);
		promoted.setLineNo(2);
		copy.getLines().add(a);
		copy.getLines().add(promoted);
		tx(() -> receiver.receiveTickets(d, Collections.singletonList(copy)));
	}

	private void movement(Store store, Long memberId, String key,
			com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType type, int points, int delta,
			String returnNumber, String programCode) {
		tx(() -> {
			com.digithink.zsretail.headoffice.model.HoLoyaltyMovement m = new com.digithink.zsretail.headoffice.model.HoLoyaltyMovement();
			m.setStoreId(store.getId());
			m.setStoreKey(key);
			m.setCardNumber("LYL-D-000009");
			m.setMemberId(memberId);
			m.setType(type);
			m.setPoints(points);
			m.setDelta(delta);
			m.setSalesNumber(CARD_TICKET);
			m.setReturnNumber(returnNumber);
			m.setProgramCode(programCode);
			session.persist(m);
			return null;
		});
	}

	private static ReturnCopyDTO cardReturn(String number, String originalStoreCode, Integer reversed, Integer givenBack,
			Object[]... lines) {
		ReturnCopyDTO copy = returned(number, originalStoreCode, lines);
		copy.setOriginalSalesNumber(CARD_TICKET);
		copy.setLoyaltyPointsReversed(reversed);
		copy.setLoyaltyPointsGivenBack(givenBack);
		return copy;
	}

	/** "STORE:removed/given back" of each store, sorted. */
	private static String taken(ForeignTicketDTO.Loyalty loyalty) {
		return loyalty.getReturnedBy().stream()
				.map(r -> r.getStoreCode() + ":" + r.getPointsReversed() + "/" + r.getPointsGivenBack())
				.sorted().collect(Collectors.joining(" "));
	}

	@Test
	@DisplayName("2e: a ticket with a card answers its points, earn base, programme and promoted line, and what every"
			+ " store's returns took: the copy's points first, else the movements (an old copy, a return not pushed yet)")
	void loyaltyOfCardTicket() throws Exception {
		org.junit.jupiter.api.Assertions.assertNull(ask(b, NUMBER).getLoyalty(), "no card: no loyalty");
		Long member = withLoyalty();
		cardTicket();
		com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType earned =
				com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType.EARNED;
		com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType reversed =
				com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType.REVERSED;
		com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType adjusted =
				com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType.ADJUSTED;
		movement(d, member, "E1", earned, 20, 20, null, "FID");

		// B's live return carries its points (5): its movement (6) is never counted on top
		tx(() -> service.liveReturn(b, cardReturn("RET-B-1", "STORE-D", 5, 0, l("A", 1, 1))));
		movement(b, member, "B1", reversed, 6, -6, "RET-B-1", "FID");
		// D's own return copied before 2e (no points): its movements, removed and given back
		tx(() -> receiver.receiveReturns(d, Collections.singletonList(cardReturn("RET-D-1", null, null, null,
				l("B", 1, 2)))));
		movement(d, member, "D1", reversed, 2, -2, "RET-D-1", "FID");
		movement(d, member, "D2", adjusted, 3, 3, "RET-D-1", "FID");
		// C's return not at the head office yet: its movement; a negative adjustment and a manual one never count
		movement(c, member, "C1", reversed, 4, -4, "RET-C-9", "FID");
		movement(c, member, "C2", adjusted, 1, -1, "RET-C-9", null);
		movement(d, member, "D3", adjusted, 50, 50, null, null);

		ForeignTicketDTO ticket = ask(c, CARD_TICKET);
		ForeignTicketDTO.Loyalty loyalty = ticket.getLoyalty();
		assertEquals("LYL-D-000009", loyalty.getCardNumber());
		assertEquals("Amel Gharbi", loyalty.getMemberName());
		assertEquals(Integer.valueOf(20), loyalty.getPointsEarned());
		assertEquals(20.0, loyalty.getEarnBase(), 1e-9);
		assertEquals("FID", loyalty.getProgramCode(), "the programme of D's EARNED movement");
		assertEquals("STORE-B:5/0 STORE-C:4/0 STORE-D:2/3", taken(loyalty));
		assertEquals("Magasin B", loyalty.getReturnedBy().stream().filter(r -> "STORE-B".equals(r.getStoreCode()))
				.findFirst().get().getStoreName());
		org.junit.jupiter.api.Assertions.assertNull(ticket.getLines().get(0).getLoyaltyEligible());
		assertEquals(Boolean.FALSE, ticket.getLines().get(1).getLoyaltyEligible(), "the promoted line earned none");

		// B's return pushed again by a copy without points (its switch turned off since): the points received are kept
		tx(() -> receiver.receiveReturns(b, Collections.singletonList(cardReturn("RET-B-1", "STORE-D", null, null,
				l("A", 1, 1)))));
		assertEquals("STORE-B:5/0 STORE-C:4/0 STORE-D:2/3", taken(ask(c, CARD_TICKET).getLoyalty()));
	}

	@Test
	@DisplayName("2e, pure: a return's copy figures win over its movements, even zero; only stores that took something")
	void takenByStore() {
		com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType reversed =
				com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType.REVERSED;
		List<Object[]> points = new ArrayList<>();
		points.add(new Object[] { 1L, "R1", 0, 0 }); // copied with zero: its movement of 9 is not counted
		points.add(new Object[] { 2L, "R2", null, null });
		List<Object[]> moved = new ArrayList<>();
		moved.add(new Object[] { 1L, "R1", reversed, 9, -9, "FID" });
		moved.add(new Object[] { 2L, "R2", reversed, 7, -7, "FID" });
		moved.add(new Object[] { 3L, null, reversed, 8, -8, "FID" }); // no return: not a return's
		Map<Long, int[]> taken = HoForeignReturnsService.takenByStore(points, moved);
		assertEquals(1, taken.size());
		assertEquals(7, taken.get(2L)[0]);
		org.junit.jupiter.api.Assertions.assertNull(HoForeignReturnsService.programCode(moved, 1L), "no EARNED row");
	}

	@Test
	@DisplayName("The API answers {error, code, params} with the refusal's status, 200 with the ticket")
	void apiAnswers() {
		HeadOfficeForeignReturnsAPI api = new HeadOfficeForeignReturnsAPI(service);
		ResponseEntity<?> found = tx(() -> api.ticket(b, NUMBER));
		assertEquals(200, found.getStatusCodeValue());
		ResponseEntity<?> off = tx(() -> api.ticket(e, NUMBER));
		assertEquals(403, off.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) off.getBody();
		assertEquals(HoForeignReturnsService.STORE_OFF, body.get("code"));
		assertTrue(body.containsKey("error") && body.containsKey("params"), body.toString());
		assertEquals(400, tx(() -> api.liveReturn(b, null)).getStatusCodeValue());
	}

	// ─── Two returns of the last unit at the same time ───────────────

	/** One live return in its own session and transaction; {@code locked} counted down once checked, then a pause. */
	private static String live(Store asking, String number, CountDownLatch locked, long pauseMs) {
		try (Session s = sessions.openSession()) {
			HoForeignReturnsService own = service(s);
			s.beginTransaction();
			try {
				own.liveReturn(asking, returned(number, "STORE-D", l("B", 1, 2)));
				s.flush();
				if (locked != null) {
					locked.countDown();
				}
				Thread.sleep(pauseMs);
				s.getTransaction().commit();
				return "SAVED";
			} catch (ForeignReturnRefusal refusal) {
				s.getTransaction().rollback();
				return refusal.getCode();
			} catch (InterruptedException interrupted) {
				s.getTransaction().rollback();
				throw new IllegalStateException(interrupted);
			}
		}
	}

	@Test
	@DisplayName("B and C return the last unit of line 2 at the same time: the second waits on the ticket's lock, counts the"
			+ " first, and is refused (409); exactly one is saved")
	void lastUnitAtOnce() throws Exception {
		CountDownLatch firstLocked = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<String> first = pool.submit(() -> live(b, "RET-B-1", firstLocked, 800));
			assertTrue(firstLocked.await(20, TimeUnit.SECONDS), "the first holds the lock");
			long started = System.nanoTime();
			Future<String> second = pool.submit(() -> live(c, "RET-C-1", null, 0));
			List<String> outcomes = new ArrayList<>();
			outcomes.add(first.get(30, TimeUnit.SECONDS));
			outcomes.add(second.get(30, TimeUnit.SECONDS));
			long waitedMs = (System.nanoTime() - started) / 1_000_000;
			assertEquals("[SAVED, " + HoForeignReturnsService.RETURN_OVER + "]", outcomes.toString());
			assertTrue(waitedMs >= 500, "the second waited for the first's commit (" + waitedMs + " ms)");
		} finally {
			pool.shutdownNow();
		}
		assertEquals(1, returnRows());
		assertEquals("1:0/2 2:1/0 3:0/1", left(ask(b, NUMBER)));
	}
}
