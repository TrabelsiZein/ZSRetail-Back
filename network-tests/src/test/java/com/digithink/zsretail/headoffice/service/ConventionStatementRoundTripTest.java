package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import javax.persistence.Entity;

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
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.convention.dto.ConventionStatementRowDTO;
import com.digithink.zsretail.core.convention.dto.ConventionStatementTicketDTO;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.service.ConventionStatementPeriod;
import com.digithink.zsretail.core.convention.service.ConventionStatementQuery;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyResultDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.store.holink.enumeration.SalesCopyType;
import com.digithink.zsretail.store.holink.repository.JpaSalesDocumentSource;
import com.digithink.zsretail.store.service.ConventionStatement;

/**
 * 3.6.0, conventions step 5, part B3, the rule that must hold: for the same period, the head office's Relevé with one
 * store kept equals that store's own Relevé to the millime, per card and in total, and its tickets behind each card.
 * End to end with the real code of both sides: a store's tickets and returns (H2), its Relevé (ConventionStatement),
 * its copies as SALES_PUSH builds them (JpaSalesDocumentSource), received by the head office (SalesCopyReceiver, H2),
 * then the head office's SQL (HoConventionStatement). The head office also holds store E's copies (kept out by the
 * store filter) and a store of its own promotions with the same code (never read). Checked live on D and E too.
 */
class ConventionStatementRoundTripTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 3);
	private static final AtomicLong NEXT = new AtomicLong(1);
	private static SessionFactory storeDatabase;
	private static SessionFactory headOfficeDatabase;

	private Session store;
	private Session headOffice;
	private ConventionStatement storeStatement;
	private HoConventionStatement headOfficeStatement;
	private SalesCopyReceiver receiver;

	private UserAccount cashier;
	private CashierSession till;
	private Item item;
	private Item stampItem;
	private Convention health;
	private Convention other;
	private ConventionCard amal;
	private ConventionCard second;
	private ConventionCard third;
	private ConventionCard otherCard;

	private Store d;
	private Store e;
	private Store local;
	private Convention hoHealth;

	@BeforeAll
	static void databases() {
		storeDatabase = database("roundtripstore", "com.digithink.zsretail.core.model",
				"com.digithink.zsretail.core.convention.model");
		headOfficeDatabase = database("roundtripho", "com.digithink.zsretail.core.model",
				"com.digithink.zsretail.core.convention.model", "com.digithink.zsretail.headoffice.model");
	}

	private static SessionFactory database(String name, String... packages) {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (String base : packages) {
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
		return configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		storeDatabase.close();
		headOfficeDatabase.close();
	}

	@BeforeEach
	void open() {
		store = storeDatabase.openSession();
		headOffice = headOfficeDatabase.openSession();
		JpaRepositoryFactory storeRepositories = new JpaRepositoryFactory(store);
		storeStatement = new ConventionStatement(storeRepositories.getRepository(SalesHeaderRepository.class),
				storeRepositories.getRepository(SalesLineRepository.class),
				storeRepositories.getRepository(ReturnLineRepository.class),
				storeRepositories.getRepository(ConventionCardRepository.class));
		JpaRepositoryFactory hoRepositories = new JpaRepositoryFactory(headOffice);
		StoreRepository stores = hoRepositories.getRepository(StoreRepository.class);
		headOfficeStatement = new HoConventionStatement(headOffice, stores);
		TransactionOperations inHeadOffice = new TransactionOperations() {
			@Override
			public <T> T execute(TransactionCallback<T> action) {
				return inTransaction(headOffice, () -> action.doInTransaction(new SimpleTransactionStatus()));
			}
		};
		receiver = new SalesCopyReceiver(hoRepositories.getRepository(HoTicketRepository.class),
				hoRepositories.getRepository(HoReturnRepository.class),
				hoRepositories.getRepository(HoSessionRepository.class), stores, inHeadOffice);
		inTransaction(store, () -> {
			for (String entity : new String[] { "ReturnLine", "ReturnHeader", "SalesLine", "SalesHeader", "CashierSession",
					"UserAccount", "Item", "ConventionCard", "Convention" }) {
				store.createQuery("delete from " + entity).executeUpdate();
			}
			cashier = new UserAccount();
			cashier.setUsername("sami");
			cashier.setFullName("Sami Caissier");
			cashier.setPassword("x");
			store.persist(cashier);
			till = new CashierSession();
			till.setSessionNumber("S-1");
			till.setCashier(cashier);
			till.setOpenedAt(LocalDateTime.of(2026, 12, 1, 8, 0));
			till.setOpeningCash(0.0);
			store.persist(till);
			item = item("PEINT");
			stampItem = item("TAX_STAMP"); // ReturnHeaderService.TAX_STAMP_CODE (package-private)
			health = convention(store, "SANTE");
			other = convention(store, "AUTRE");
			amal = card(store, health, "SANTE-00001", "Amal Ben Salah");
			second = card(store, health, "SANTE-00002", null);
			third = card(store, health, "SANTE-00003", null);
			otherCard = card(store, other, "AUTRE-00001", null);
			return null;
		});
		inTransaction(headOffice, () -> {
			for (String entity : new String[] { "HoReturnLine", "HoReturn", "HoTicketLine", "HoTicketPayment", "HoTicket",
					"HoSession", "Store", "ConventionCard", "Convention" }) {
				headOffice.createQuery("delete from " + entity).executeUpdate();
			}
			d = hoStore("STORE-D", "HEAD_OFFICE");
			e = hoStore("STORE-E", "HEAD_OFFICE");
			local = hoStore("STORE-L", "LOCAL");
			hoHealth = convention(headOffice, "SANTE");
			card(headOffice, hoHealth, "SANTE-00001", "Amal Ben Salah");
			card(headOffice, hoHealth, "SANTE-00002", null);
			card(headOffice, hoHealth, "SANTE-00003", null);
			return null;
		});
	}

	@AfterEach
	void closeSessions() {
		store.close();
		headOffice.close();
	}

	private static <T> T inTransaction(Session session, Supplier<T> work) {
		session.beginTransaction();
		try {
			T result = work.get();
			session.getTransaction().commit();
			return result;
		} catch (RuntimeException failed) {
			session.getTransaction().rollback();
			throw failed;
		} finally {
			session.clear();
		}
	}

	private <T> T atStore(Supplier<T> work) {
		return inTransaction(store, work);
	}

	private <T> T atHeadOffice(Supplier<T> work) {
		return inTransaction(headOffice, work);
	}

	private Item item(String code) {
		Item i = new Item();
		i.setItemCode(code);
		i.setName(code);
		store.persist(i);
		return i;
	}

	private static Convention convention(Session session, String code) {
		Convention c = new Convention();
		c.setCode(code);
		c.setName("Convention " + code);
		c.setOrganisation("Ministère");
		c.setStartDate(LocalDate.of(2026, 1, 1));
		c.setStatus(ConventionStatus.ACTIVE);
		session.persist(c);
		return c;
	}

	private static ConventionCard card(Session session, Convention convention, String number, String holder) {
		ConventionCard c = new ConventionCard();
		c.setCardNumber(number);
		c.setConvention(convention);
		c.setHolderName(holder);
		session.persist(c);
		return c;
	}

	private Store hoStore(String code, String ownerPromotions) {
		Store s = new Store();
		s.setCode(code);
		s.setName("Magasin " + code.substring(6));
		s.setOwnerPromotions(ownerPromotions);
		s.setApiKeyHash("hash-" + code);
		headOffice.persist(s);
		return s;
	}

	// ─── The store's tickets, as B1's test writes them ───────────────

	private static Object[] line(String quantity, double unitTtc, double ttc, Double amount) {
		return new Object[] { quantity, unitTtc, ttc, amount };
	}

	private SalesHeader sold(Convention convention, ConventionCard card, LocalDateTime completed, TransactionStatus status,
			Boolean use, Double loyalty, Double ticketDiscount, boolean stamp, Object[]... lines) {
		return atStore(() -> {
			SalesHeader t = new SalesHeader();
			t.setSalesNumber("T-" + NEXT.getAndIncrement());
			t.setSalesDate(completed.minusMinutes(5));
			t.setCompletedDate(completed);
			t.setStatus(status);
			t.setConventionId(convention.getId());
			t.setConventionCardId(card.getId());
			t.setConventionUse(use);
			t.setLoyaltyDeductionAmount(loyalty);
			t.setDiscountAmount(ticketDiscount == null ? 0.0 : ticketDiscount);
			t.setCashierSession(store.get(CashierSession.class, till.getId()));
			t.setCreatedByUser(store.get(UserAccount.class, cashier.getId()));
			store.persist(t);
			for (Object[] spec : lines) {
				persistLine(t, item, (String) spec[0], (Double) spec[1], (Double) spec[2], (Double) spec[3]);
			}
			if (stamp) {
				persistLine(t, stampItem, "1", 1.0, 1.0, null);
			}
			return t;
		});
	}

	private void persistLine(SalesHeader t, Item of, String quantity, double unitTtc, double ttc, Double amount) {
		SalesLine l = new SalesLine();
		l.setSalesHeader(t);
		l.setItem(store.get(Item.class, of.getId()));
		l.setQuantity(new BigDecimal(quantity));
		l.setUnitPrice(unitTtc);
		l.setUnitPriceIncludingVat(unitTtc);
		l.setLineTotal(ttc);
		l.setLineTotalIncludingVat(ttc);
		l.setConventionAmount(amount);
		store.persist(l);
	}

	private void returned(SalesHeader ticket, LocalDateTime date, String quantity) {
		atStore(() -> {
			SalesHeader sale = store.get(SalesHeader.class, ticket.getId());
			List<SalesLine> all = store.createQuery("from SalesLine l where l.salesHeader = :t order by l.id",
					SalesLine.class).setParameter("t", sale).getResultList();
			ReturnHeader r = new ReturnHeader();
			r.setReturnNumber("R-" + NEXT.getAndIncrement());
			r.setReturnDate(date);
			r.setOriginalSalesHeader(sale);
			r.setStatus(TransactionStatus.COMPLETED);
			store.persist(r);
			ReturnLine rl = new ReturnLine();
			rl.setReturnHeader(r);
			rl.setOriginalSalesLine(all.get(0));
			rl.setItem(store.get(Item.class, item.getId()));
			rl.setQuantity(new BigDecimal(quantity));
			rl.setUnitPrice(0.0);
			rl.setUnitPriceIncludingVat(0.0);
			rl.setLineTotal(0.0);
			rl.setLineTotalIncludingVat(0.0);
			store.persist(rl);
			return null;
		});
	}

	private static LocalDateTime dec(int day, int hour) {
		return LocalDateTime.of(2026, 12, day, hour, 0);
	}

	/**
	 * December at store D: a capped line with the stamp; a ticket discount in amount; points (a payment) on a REFUNDED
	 * ticket; a partial return; a ticket of 31 December returned in full on 1 January; three thirds of 10.000 returned
	 * one by one. Not taken: a card without benefit, a held one, a cancelled one, another convention, November.
	 */
	private void storeData() {
		sold(health, amal, dec(2, 10), TransactionStatus.COMPLETED, true, null, null, true, line("1", 100.0, 90.0, 40.0));
		sold(health, amal, dec(4, 10), TransactionStatus.COMPLETED, true, null, 7.5, false,
				line("2", 25.0, 50.0, 50.0), line("1", 25.0, 25.0, null));
		sold(health, amal, dec(6, 10), TransactionStatus.REFUNDED, true, 20.0, null, false, line("2", 50.0, 100.0, 100.0));
		SalesHeader partial = sold(health, second, dec(8, 10), TransactionStatus.COMPLETED, true, null, null, false,
				line("3", 12.5, 30.0, 30.0));
		returned(partial, dec(10, 11), "1");
		SalesHeader late = sold(health, second, dec(31, 23), TransactionStatus.COMPLETED, false, null, null, false,
				line("1", 20.0, 16.0, 16.0));
		returned(late, LocalDateTime.of(2027, 1, 1, 9, 0), "1");
		SalesHeader thirds = sold(health, third, dec(15, 10), TransactionStatus.COMPLETED, true, null, null, false,
				line("3", 3.3333333, 10.0, 10.0));
		for (int day = 16; day <= 18; day++) {
			returned(thirds, dec(day, 10), "1");
		}
		sold(health, amal, dec(11, 10), TransactionStatus.COMPLETED, null, null, null, false, line("1", 10.0, 10.0, null));
		sold(health, amal, dec(13, 10), TransactionStatus.PENDING, null, null, null, false, line("1", 10.0, 8.0, null));
		sold(health, amal, dec(14, 10), TransactionStatus.CANCELLED, true, null, null, false, line("1", 10.0, 8.0, 8.0));
		sold(other, otherCard, dec(14, 11), TransactionStatus.COMPLETED, true, null, null, false,
				line("1", 10.0, 8.0, 8.0));
		sold(health, amal, LocalDateTime.of(2026, 11, 30, 10, 0), TransactionStatus.COMPLETED, true, null, null, false,
				line("1", 10.0, 8.0, 8.0));
	}

	/** Every document of the store as SALES_PUSH sends it, received by the head office as store D. */
	private void push() {
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(store);
		JpaSalesDocumentSource copies = new JpaSalesDocumentSource(repositories.getRepository(SalesHeaderRepository.class),
				repositories.getRepository(SalesLineRepository.class), repositories.getRepository(PaymentRepository.class),
				repositories.getRepository(ReturnHeaderRepository.class),
				repositories.getRepository(ReturnLineRepository.class), null, null, null, null,
				repositories.getRepository(ConventionCardRepository.class));
		List<TicketCopyDTO> tickets = new ArrayList<>();
		for (Long id : atStore(() -> store.createQuery("select h.id from SalesHeader h", Long.class).getResultList())) {
			tickets.add(atStore(() -> (TicketCopyDTO) copies.loadCopy(SalesCopyType.TICKET, id)));
		}
		List<ReturnCopyDTO> returns = new ArrayList<>();
		for (Long id : atStore(() -> store.createQuery("select r.id from ReturnHeader r", Long.class).getResultList())) {
			returns.add(atStore(() -> (ReturnCopyDTO) copies.loadCopy(SalesCopyType.RETURN, id)));
		}
		accepted(receiver.receiveTickets(d, tickets));
		accepted(receiver.receiveReturns(d, returns));
	}

	private static void accepted(List<SalesCopyResultDTO> results) {
		for (SalesCopyResultDTO result : results) {
			assertTrue(result.isAccepted(), "refused: " + result);
		}
	}

	/** Other stores' copies at the head office: E (the same card, kept out by the store filter), a LOCAL store's. */
	private void otherStores() {
		atHeadOffice(() -> {
			for (Store other : new Store[] { e, local }) {
				HoTicket t = new HoTicket();
				t.setStore(headOffice.getReference(Store.class, other.getId()));
				t.setSalesNumber("T-1"); // the same number as D's first: by store, never mixed
				t.setSalesDate(dec(3, 9));
				t.setCompletedDate(dec(3, 10));
				t.setStatus("COMPLETED");
				t.setConventionCode("SANTE");
				t.setConventionCardNumber("SANTE-00001");
				t.setConventionUse(true);
				t.setConventionPublicAmount(77.0);
				t.setConventionPaidAmount(70.0);
				t.setConventionAmount(70.0);
				headOffice.persist(t);
			}
			return null;
		});
	}

	private static ConventionStatementPeriod december() {
		return ConventionStatementPeriod.of(null, null, TODAY);
	}

	@SuppressWarnings("unchecked")
	private static List<ConventionStatementRowDTO> rows(Map<String, Object> answer) {
		return (List<ConventionStatementRowDTO>) answer.get("content");
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> totals(Map<String, Object> answer) {
		return (Map<String, Object>) answer.get("totals");
	}

	@SuppressWarnings("unchecked")
	private static List<ConventionStatementTicketDTO> tickets(Map<String, Object> answer) {
		return (List<ConventionStatementTicketDTO>) answer.get("tickets");
	}

	private static void same(BigDecimal expected, Object actual, String what) {
		assertEquals(0, expected.compareTo((BigDecimal) actual), what + ": store " + expected + ", head office " + actual);
	}

	@Test
	@DisplayName("One store kept: the head office's Relevé = the store's own, per card and in total, to the millime; its"
			+ " by-store row too; every store: by card total = by store total")
	void oneStoreEqualsTheStore() {
		storeData();
		push();
		otherStores();
		Map<String, Object> own = atStore(() -> storeStatement.statement(health, december(), null, 0, 100));
		Map<String, Object> network = atHeadOffice(() -> headOfficeStatement.statement(hoHealth, december(),
				ConventionStatementQuery.of("card", d.getId(), null, 0, 100)));
		List<ConventionStatementRowDTO> mine = rows(own);
		List<ConventionStatementRowDTO> theirs = rows(network);
		assertEquals(3, mine.size());
		assertEquals(mine.size(), theirs.size());
		for (int i = 0; i < mine.size(); i++) {
			ConventionStatementRowDTO a = mine.get(i);
			ConventionStatementRowDTO b = theirs.get(i);
			assertEquals(a.getCardNumber(), b.getCardNumber());
			assertEquals(a.getHolderName(), b.getHolderName());
			assertEquals(a.getTickets(), b.getTickets(), a.getCardNumber() + " uses");
			same(a.getPublicAmount(), b.getPublicAmount(), a.getCardNumber() + " public");
			same(a.getPaidAmount(), b.getPaidAmount(), a.getCardNumber() + " paid");
			same(a.getDiscountAmount(), b.getDiscountAmount(), a.getCardNumber() + " discount");
		}
		for (String key : new String[] { "publicAmount", "paidAmount", "discountAmount" }) {
			same((BigDecimal) totals(own).get(key), totals(network).get(key), "total " + key);
		}
		assertEquals(((Number) totals(own).get("tickets")).longValue(), totals(network).get("tickets"));
		assertEquals(((Number) totals(own).get("cards")).longValue(), totals(network).get("cards"));
		// Its row of the view by store: the same
		ConventionStatementRowDTO row = rows(atHeadOffice(() -> headOfficeStatement.statement(hoHealth, december(),
				ConventionStatementQuery.of("store", d.getId(), null, 0, 20)))).get(0);
		assertEquals("STORE-D", row.getStoreCode());
		same((BigDecimal) totals(own).get("publicAmount"), row.getPublicAmount(), "D's row public");
		same((BigDecimal) totals(own).get("paidAmount"), row.getPaidAmount(), "D's row paid");
		// Every store: E's ticket in, the LOCAL store's never; the two views' totals equal
		Map<String, Object> byCard = atHeadOffice(() -> headOfficeStatement.statement(hoHealth, december(),
				ConventionStatementQuery.of("card", null, null, 0, 100)));
		Map<String, Object> byStore = atHeadOffice(() -> headOfficeStatement.statement(hoHealth, december(),
				ConventionStatementQuery.of("store", null, null, 0, 100)));
		same(((BigDecimal) totals(own).get("publicAmount")).add(new BigDecimal("77")), totals(byCard).get("publicAmount"),
				"every store");
		assertEquals(2, rows(byStore).size());
		for (String key : new String[] { "tickets", "publicAmount", "paidAmount", "discountAmount" }) {
			assertEquals(totals(byCard).get(key), totals(byStore).get(key), "by card = by store: " + key);
		}
	}

	@Test
	@DisplayName("One store kept, a card's tickets: the same tickets as the store's, each with the same figures, returns"
			+ " (January's and the thirds), net and \"rendu\"")
	void ticketsEqualTheStore() {
		storeData();
		push();
		otherStores();
		for (ConventionCard card : new ConventionCard[] { amal, second, third }) {
			Map<String, Object> own = atStore(() -> storeStatement.tickets(health, card, december()));
			ConventionCard hoCard = atHeadOffice(() -> headOffice.createQuery(
					"from ConventionCard c where c.cardNumber = :n", ConventionCard.class)
					.setParameter("n", card.getCardNumber()).getSingleResult());
			Map<String, Object> network = atHeadOffice(() -> headOfficeStatement.tickets(hoHealth, hoCard, d.getId(),
					december(), 0, 50));
			List<ConventionStatementTicketDTO> mine = tickets(own);
			List<ConventionStatementTicketDTO> theirs = tickets(network);
			assertEquals(mine.size(), theirs.size(), card.getCardNumber());
			for (int i = 0; i < mine.size(); i++) {
				ConventionStatementTicketDTO a = mine.get(i);
				ConventionStatementTicketDTO b = theirs.get(i);
				String what = card.getCardNumber() + " " + a.getSalesNumber();
				assertEquals(a.getSalesNumber(), b.getSalesNumber(), what);
				assertEquals(a.getUse(), b.getUse(), what);
				assertEquals(a.isReturnedInFull(), b.isReturnedInFull(), what + " rendu");
				same(a.getPublicAmount(), b.getPublicAmount(), what + " public");
				same(a.getPaidAmount(), b.getPaidAmount(), what + " paid");
				same(a.getNetPublicAmount(), b.getNetPublicAmount(), what + " net public");
				same(a.getNetPaidAmount(), b.getNetPaidAmount(), what + " net paid");
				assertEquals(a.getReturns().size(), b.getReturns().size(), what + " returns");
				for (int j = 0; j < a.getReturns().size(); j++) {
					assertEquals(a.getReturns().get(j).getReturnNumber(), b.getReturns().get(j).getReturnNumber(), what);
					same(a.getReturns().get(j).getPublicAmount(), b.getReturns().get(j).getPublicAmount(), what);
				}
				assertEquals("STORE-D", b.getStoreCode());
			}
			same((BigDecimal) totals(own).get("publicAmount"), totals(network).get("publicAmount"),
					card.getCardNumber() + " total");
		}
	}
}
