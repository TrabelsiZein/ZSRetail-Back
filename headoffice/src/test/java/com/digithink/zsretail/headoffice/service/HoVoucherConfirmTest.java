package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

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

import com.digithink.zsretail.core.link.dto.ForeignVoucherDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.PaymentCopyDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyResultDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.link.dto.VoucherUseRequestDTO;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.headoffice.controller.HeadOfficeHeartbeatAPI;
import com.digithink.zsretail.headoffice.controller.HoVoucherHoldsAPI;
import com.digithink.zsretail.headoffice.dto.VoucherHoldDTO;
import com.digithink.zsretail.headoffice.model.HoDownChange;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoDownChangeRepository;
import com.digithink.zsretail.headoffice.repository.HoDownSequenceRepository;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 3.7.0, exchange step 3, part 3f: what the ticket copies say about the holds. A checked voucher payment confirms the
 * sale's hold (once, whatever the copy is sent again), a use confirmed outside the issuing store is copied down to it
 * alone (VOUCHER_USES), a voucher payment not checked releases the hold of a lost answer (the store reports that use
 * itself); the holds never confirmed are listed and released by hand only; a store without sales push cannot hold
 * another store's voucher; a switch turned off with open holds. Same bed as HoVoucherCountingTest (H2, real
 * repositories, receiver and copies down feed). Store D issues, B and C take part.
 */
class HoVoucherConfirmTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 13, 10, 0);
	private static final LocalDate EXPIRY = LocalDate.of(2027, 1, 12);
	private static final String VOUCHER = "VOU-STORE-D-202612-000001";
	private static final String SALE_B = "STORE-B261213001";

	private static SessionFactory sessions;

	private Session session;
	private HoForeignVouchersService service;
	private SalesCopyReceiver receiver;
	private CopiesDownFeed feed;
	private HoVoucherUsesDownProvider provider;
	private HoVoucherHolds holds;
	private HoVoucherUseRepository useRepository;
	private HoVoucherRepository voucherRepository;
	private LocalDateTime clock = NOW;
	private Store b;
	private Store c;
	private Store d;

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
						"jdbc:h2:mem:hovoucherconfirm;DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=20000")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	@BeforeEach
	void setUp() throws Exception {
		session = sessions.openSession();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		voucherRepository = repositories.getRepository(HoVoucherRepository.class);
		useRepository = repositories.getRepository(HoVoucherUseRepository.class);
		StoreRepository storeRepository = repositories.getRepository(StoreRepository.class);
		service = new HoForeignVouchersService(voucherRepository, useRepository, storeRepository,
				HoForeignVouchersService.DEFAULT_ISSUER_OFFLINE_SECONDS, () -> clock);
		HoVoucherRegistry registry = new HoVoucherRegistry(voucherRepository, storeRepository, useRepository);
		provider = new HoVoucherUsesDownProvider(useRepository);
		feed = new CopiesDownFeed(repositories.getRepository(HoDownChangeRepository.class),
				repositories.getRepository(HoDownSequenceRepository.class), Collections.singletonList(provider),
				TransactionOperations.withoutTransaction(), TransactionOperations.withoutTransaction());
		HoVoucherUseConfirmer confirmer = new HoVoucherUseConfirmer(voucherRepository, useRepository, storeRepository,
				() -> clock);
		confirmer.setFeed(feed);
		holds = new HoVoucherHolds(useRepository, voucherRepository, HoVoucherHolds.DEFAULT_UNCONFIRMED_AFTER_HOURS,
				() -> clock);
		// The receiver's transaction per copy is the test's own (tx around receiveTickets)
		receiver = new SalesCopyReceiver(repositories.getRepository(HoTicketRepository.class),
				repositories.getRepository(HoReturnRepository.class), repositories.getRepository(HoSessionRepository.class),
				storeRepository, TransactionOperations.withoutTransaction());
		set(receiver, "voucherRegistry", registry);
		set(receiver, "voucherConfirmer", confirmer);
		tx(() -> {
			for (String entity : new String[] { "HoDownChange", "HoDownSequence", "HoTicketPayment", "HoTicketLine",
					"HoTicket", "HoVoucherUse", "HoVoucher", "HoReturnLine", "HoReturn", "Store" }) {
				session.createQuery("delete from " + entity).executeUpdate();
			}
			return null;
		});
		b = store("STORE-B");
		c = store("STORE-C");
		d = store("STORE-D");
		pushed(d, "RET-202612-000001", VOUCHER, 30.0);
	}

	@AfterEach
	void tearDown() {
		session.close();
	}

	private static void set(Object target, String name, Object value) throws Exception {
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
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

	private Store store(String code) {
		return tx(() -> {
			Store store = new Store();
			store.setCode(code);
			store.setName("Magasin " + code.substring(6));
			store.setApiKeyHash("hash-" + code);
			store.setForeignVouchers(true);
			store.setLastContact(NOW.minusSeconds(30));
			session.persist(store);
			return store;
		});
	}

	private Store update(Store store, java.util.function.Consumer<Store> change) {
		return tx(() -> {
			Store row = session.get(Store.class, store.getId());
			change.accept(row);
			return row;
		});
	}

	private void pushed(Store store, String returnNumber, String voucherNumber, Double amount) {
		ReturnCopyDTO copy = new ReturnCopyDTO();
		copy.setReturnNumber(returnNumber);
		copy.setReturnDate(NOW.minusDays(1));
		copy.setStatus("COMPLETED");
		copy.setVoucherNumber(voucherNumber);
		copy.setVoucherAmount(amount);
		copy.setVoucherExpiryDate(EXPIRY);
		tx(() -> {
			receiver.saveReturn(store, copy);
			return null;
		});
	}

	private ForeignVoucherDTO ask(Store asking, String number) {
		return tx(() -> service.voucher(asking, number));
	}

	private ForeignVoucherDTO hold(Store asking, String number, String sale, Double amount) {
		return tx(() -> service.hold(asking, number, new VoucherUseRequestDTO(sale, amount)));
	}

	private static PaymentCopyDTO payment(String method, double amount, String voucherNumber, String voucherStore) {
		PaymentCopyDTO payment = new PaymentCopyDTO();
		payment.setPaymentMethodCode(method);
		payment.setPaymentMethodName(method);
		payment.setAmount(amount);
		payment.setPaymentDate(NOW);
		payment.setVoucherNumber(voucherNumber);
		payment.setVoucherStoreCode(voucherStore);
		return payment;
	}

	private static TicketCopyDTO ticket(String salesNumber, PaymentCopyDTO... payments) {
		TicketCopyDTO copy = new TicketCopyDTO();
		copy.setSalesNumber(salesNumber);
		copy.setSalesDate(NOW);
		copy.setCompletedDate(NOW);
		copy.setStatus("COMPLETED");
		double total = 0;
		for (PaymentCopyDTO payment : payments) {
			total += payment.getAmount();
		}
		copy.setTotalAmount(total);
		copy.setPaidAmount(total);
		copy.getPayments().addAll(Arrays.asList(payments));
		return copy;
	}

	private SalesCopyResultDTO receive(Store store, TicketCopyDTO copy) {
		return tx(() -> receiver.receiveTickets(store, Collections.singletonList(copy))).get(0);
	}

	private List<HoVoucherUse> uses() {
		return tx(() -> session.createQuery("from HoVoucherUse u order by u.id", HoVoucherUse.class).getResultList());
	}

	private List<HoDownChange> changes() {
		return tx(() -> session.createQuery("from HoDownChange c where c.domain = :d order by c.id", HoDownChange.class)
				.setParameter("d", DataDomain.VOUCHER_USES).getResultList());
	}

	@Test
	@DisplayName("Confirm: B's copy with the checked payment confirms its hold, copied down to D alone; sent again: no change")
	void confirmedOnceAndCopiedDown() {
		hold(b, VOUCHER, SALE_B, 12.0);
		clock = NOW.plusMinutes(30);
		TicketCopyDTO copy = ticket(SALE_B, payment("CASH", 8.0, null, null),
				payment("RETURN_VOUCHER", 12.0, VOUCHER, "STORE-D"));
		assertTrue(receive(b, copy).isAccepted());

		List<HoVoucherUse> uses = uses();
		assertEquals(1, uses.size());
		HoVoucherUse use = uses.get(0);
		assertEquals(HoVoucherUse.CONFIRMED, use.getStatus());
		assertEquals(12.0, use.getAmount());
		assertEquals(NOW.plusMinutes(30), use.getConfirmedAt());
		clock = NOW; // D answered within the offline delay
		assertEquals(18.0, ask(c, VOUCHER).getRest(), "a confirmed use still counted against the rest");
		List<HoDownChange> changes = changes();
		assertEquals(1, changes.size());
		assertEquals("USE:" + use.getId(), changes.get(0).getRecordCode());
		assertEquals(d.getId(), changes.get(0).getStoreId(), "addressed to the issuing store only");
		long version = changes.get(0).getChangeVersion();
		assertEquals(version, feed.lastVersionForStore(DataDomain.VOUCHER_USES, d.getId()));
		assertNull(feed.lastVersionForStore(DataDomain.VOUCHER_USES, b.getId()));

		// The same copy again (a push repeated after a lost answer): one use, one change, same number
		assertTrue(receive(b, copy).isAccepted());
		assertEquals(1, uses().size());
		assertEquals(1, changes().size());
		assertEquals(version, changes().get(0).getChangeVersion());
		assertEquals(18.0, ask(c, VOUCHER).getRest());
	}

	@Test
	@DisplayName("The copy down's record: D gets it, any other store gets the code as removed; the backfill targets D")
	void providerLoadsForTheIssuerOnly() {
		hold(b, VOUCHER, SALE_B, 12.0);
		receive(b, ticket(SALE_B, payment("RETURN_VOUCHER", 12.0, VOUCHER, "STORE-D")));
		String code = changes().get(0).getRecordCode();

		Map<String, JsonNode> forD = tx(() -> provider.load(d, Collections.singletonList(code)));
		JsonNode record = forD.get(code);
		assertNotNull(record);
		assertEquals(VOUCHER, record.get("voucherNumber").asText());
		assertEquals("STORE-B", record.get("storeCode").asText());
		assertEquals(SALE_B, record.get("salesNumber").asText());
		assertEquals(12.0, record.get("amount").asDouble());
		assertEquals("2026-12-13T10:00:00", record.get("usedAt").asText());
		assertTrue(tx(() -> provider.load(c, Collections.singletonList(code))).isEmpty());
		assertTrue(tx(() -> provider.load(d, Arrays.asList("USE:x", "OTHER:1"))).isEmpty());

		Map<String, StoreTargets> targets = tx(() -> provider.currentTargets());
		assertEquals(1, targets.size());
		assertEquals(Collections.singleton(d.getId()), targets.get(code).getStoreIds());
	}

	@Test
	@DisplayName("D's own voucher used at D and confirmed: counted, nothing copied down (D already has it)")
	void ownUseNotCopiedDown() {
		hold(d, VOUCHER, "STORE-D261213001", 10.0);
		receive(d, ticket("STORE-D261213001", payment("RETURN_VOUCHER", 10.0, VOUCHER, "STORE-D")));
		assertEquals(HoVoucherUse.CONFIRMED, uses().get(0).getStatus());
		assertTrue(changes().isEmpty());
		assertTrue(tx(() -> provider.currentTargets()).isEmpty());
	}

	@Test
	@DisplayName("Lost answer: B's copy names the voucher without its store: B's hold released (SALES_COPY), counted once")
	void lostAnswerReleased() {
		hold(b, VOUCHER, SALE_B, 12.0);
		assertEquals(18.0, ask(c, VOUCHER).getRest());
		receive(b, ticket(SALE_B, payment("RETURN_VOUCHER", 12.0, VOUCHER, null)));

		HoVoucherUse use = uses().get(0);
		assertEquals(HoVoucherUse.RELEASED, use.getStatus());
		assertEquals(HoVoucherUse.BY_SALES_COPY, use.getReleasedBy());
		assertTrue(changes().isEmpty());
		// B reports the use itself as unchecked; the head office no longer counts the hold
		assertEquals(30.0, ask(c, VOUCHER).getRest());
		// sent again: nothing more
		receive(b, ticket(SALE_B, payment("RETURN_VOUCHER", 12.0, VOUCHER, null)));
		assertEquals(1, uses().size());
		assertEquals(HoVoucherUse.RELEASED, uses().get(0).getStatus());
	}

	@Test
	@DisplayName("A checked payment without a live hold (released, or none) is recorded CONFIRMED; the copy's amount wins")
	void confirmedWithoutLiveHold() {
		hold(b, VOUCHER, SALE_B, 12.0);
		tx(() -> service.release(b, VOUCHER, new VoucherUseRequestDTO(SALE_B, 12.0)));
		assertEquals(HoVoucherUse.RELEASED, uses().get(0).getStatus());
		receive(b, ticket(SALE_B, payment("RETURN_VOUCHER", 12.0, VOUCHER, "STORE-D")));
		assertEquals(HoVoucherUse.CONFIRMED, uses().get(0).getStatus());

		// No hold at all (C's sale), and a hold whose amount differs from the copy (B's second sale)
		receive(c, ticket("STORE-C261213001", payment("RETURN_VOUCHER", 5.0, VOUCHER, "STORE-D")));
		hold(b, VOUCHER, "STORE-B261213002", 6.0);
		receive(b, ticket("STORE-B261213002", payment("RETURN_VOUCHER", 4.0, VOUCHER, "STORE-D"),
				payment("RETURN_VOUCHER", 3.0, VOUCHER, "STORE-D")));
		List<HoVoucherUse> uses = uses();
		assertEquals(3, uses.size());
		assertEquals(HoVoucherUse.CONFIRMED, uses.get(1).getStatus());
		assertEquals(5.0, uses.get(1).getAmount());
		assertEquals(7.0, uses.get(2).getAmount(), "the sale's payments of the voucher, summed");
		assertEquals(30.0 - 12 - 5 - 7, ask(c, VOUCHER).getRest(), 0.0005);
		assertEquals(3, changes().size());

		// A copy not completed, or naming an unknown voucher: nothing
		TicketCopyDTO draft = ticket("STORE-C261213002", payment("RETURN_VOUCHER", 1.0, VOUCHER, "STORE-D"));
		draft.setStatus("PENDING");
		receive(c, draft);
		receive(c, ticket("STORE-C261213003", payment("RETURN_VOUCHER", 1.0, "VOU-STORE-D-209912-000009", "STORE-D")));
		assertEquals(3, uses().size());
	}

	@Test
	@DisplayName("Unconfirmed list: holds older than 24 h only; release by hand keeps the login; 409 confirmed, 404 unknown")
	void unconfirmedAndReleasedByHand() {
		clock = NOW.minusHours(25);
		hold(b, VOUCHER, SALE_B, 12.0);
		clock = NOW.minusHours(1);
		hold(c, VOUCHER, "STORE-C261213001", 5.0);
		hold(c, VOUCHER, "STORE-C261213002", 3.0);
		receive(c, ticket("STORE-C261213002", payment("RETURN_VOUCHER", 3.0, VOUCHER, "STORE-D")));
		clock = NOW;

		List<VoucherHoldDTO> list = tx(() -> holds.unconfirmed());
		assertEquals(1, list.size());
		VoucherHoldDTO row = list.get(0);
		assertEquals("STORE-B", row.getStoreCode());
		assertEquals(VOUCHER, row.getVoucherNumber());
		assertEquals("STORE-D", row.getVoucherStoreCode());
		assertEquals(12.0, row.getAmount());
		assertEquals(SALE_B, row.getSalesNumber());
		assertEquals(25L, row.getAgeHours());
		assertEquals(10.0, ask(d, VOUCHER).getRest(), "nothing released automatically");

		UserAccount admin = new UserAccount();
		admin.setUsername("admin.siege");
		VoucherHoldDTO released = tx(() -> holds.release(row.getId(), admin));
		assertEquals(HoVoucherUse.RELEASED, released.getStatus());
		assertEquals("admin.siege", released.getReleasedBy());
		assertEquals("admin.siege", tx(() -> useRepository.findById(row.getId()).get().getReleasedBy()));
		assertEquals(22.0, ask(d, VOUCHER).getRest());
		assertTrue(tx(() -> holds.unconfirmed()).isEmpty());
		assertEquals("admin.siege", tx(() -> holds.release(row.getId(), null)).getReleasedBy(), "again: no change");

		Long confirmed = uses().stream().filter(u -> HoVoucherUse.CONFIRMED.equals(u.getStatus())).findFirst().get()
				.getId();
		assertEquals(HoForeignVouchersService.USE_CONFIRMED,
				assertThrows(ForeignReturnRefusal.class, () -> tx(() -> holds.release(confirmed, admin))).getCode());
		ForeignReturnRefusal unknown = assertThrows(ForeignReturnRefusal.class, () -> tx(() -> holds.release(999999L, admin)));
		assertEquals(404, unknown.getStatus());
		assertEquals(HoVoucherHolds.HOLD_UNKNOWN, unknown.getCode());
	}

	@Test
	@DisplayName("The API: the list needs the vouchers page's right (3g), the release its own right (403 with the right's name)")
	void apiRights() {
		java.util.Set<String> granted = new java.util.HashSet<>();
		HoVoucherHoldsAPI api = new HoVoucherHoldsAPI(holds, new CurrentUserProvider() {
			@Override
			public boolean currentUserHasPermission(String permissionKey) {
				return granted.contains(permissionKey);
			}

			@Override
			public UserAccount getCurrentUser() {
				return null;
			}
		});
		ResponseEntity<?> refused = api.release(1L);
		assertEquals(403, refused.getStatusCodeValue());
		assertEquals("VOUCHER_HOLDS_FORBIDDEN", ((Map<?, ?>) refused.getBody()).get("code"));
		assertEquals(ZZDataInitializer.VOUCHER_HOLDS_RELEASE_PERMISSION,
				((Map<?, ?>) ((Map<?, ?>) refused.getBody()).get("params")).get("permission"));
		assertEquals(403, api.unconfirmed().getStatusCodeValue());

		granted.add("read:admin-headoffice-stores");
		assertEquals(403, api.unconfirmed().getStatusCodeValue(), "3g: the Stores page's right is not enough any more");
		granted.add("read:admin-headoffice-vouchers");
		ResponseEntity<?> list = tx(() -> api.unconfirmed());
		assertEquals(200, list.getStatusCodeValue());
		assertEquals(24L, ((Map<?, ?>) list.getBody()).get("afterHours"));
		granted.add(ZZDataInitializer.VOUCHER_HOLDS_RELEASE_PERMISSION);
		ResponseEntity<?> unknown = tx(() -> api.release(999999L));
		assertEquals(404, unknown.getStatusCodeValue());
		assertEquals(HoVoucherHolds.HOLD_UNKNOWN, ((Map<?, ?>) unknown.getBody()).get("code"));
	}

	/** A return copy whose voucher carries its used amount (null: unknown) and the return's status. */
	private void pushedUsed(Store store, String returnNumber, String voucherNumber, Double amount, Double used,
			String status) {
		ReturnCopyDTO copy = new ReturnCopyDTO();
		copy.setReturnNumber(returnNumber);
		copy.setReturnDate(NOW.minusDays(1));
		copy.setStatus(status);
		copy.setVoucherNumber(voucherNumber);
		copy.setVoucherAmount(amount);
		copy.setVoucherUsedAmount(used);
		copy.setVoucherExpiryDate(EXPIRY);
		tx(() -> {
			receiver.saveReturn(store, copy);
			return null;
		});
	}

	@Test
	@DisplayName("After the step 3 screen test: an over-used voucher shows its negative rest, OVER_USED and the amount;"
			+ " used up, closed and open on the page and in the filter; the tiles; one WARN line, not again")
	@SuppressWarnings("unchecked")
	void overUsedVoucherShown() {
		ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory
				.getLogger(HoVoucherRegistry.class);
		ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs = new ch.qos.logback.core.read.ListAppender<>();
		logs.start();
		logger.addAppender(logs);
		try {
			hold(b, VOUCHER, SALE_B, 12.0);
			assertTrue(receive(b, ticket(SALE_B, payment("RETURN_VOUCHER", 12.0, VOUCHER, "STORE-D"))).isAccepted());
			// D took 25 of it without the head office (offline), and reports it with its return copy
			pushedUsed(d, "RET-202612-000001", VOUCHER, 30.0, 25.0, "COMPLETED");
			pushedUsed(d, "RET-202612-000003", "VOU-STORE-D-202612-000002", 10.0, 10.0, "COMPLETED");
			pushedUsed(d, "RET-202612-000004", "VOU-STORE-D-202612-000003", 15.0, null, "CANCELLED");
			pushed(b, "RET-202612-000002", "VOU-STORE-B-202612-000001", 20.0);
			pushedUsed(d, "RET-202612-000001", VOUCHER, 30.0, 25.0, "COMPLETED"); // the same copy again

			java.util.List<String> warnings = new java.util.ArrayList<>();
			for (ch.qos.logback.classic.spi.ILoggingEvent event : logs.list) {
				if (event.getLevel() == ch.qos.logback.classic.Level.WARN) {
					warnings.add(event.getFormattedMessage());
				}
			}
			assertEquals(1, warnings.size(), warnings.toString());
			assertTrue(warnings.get(0).contains("'" + VOUCHER + "'") && warnings.get(0).contains("over-used by 7.0"),
					warnings.get(0));
		} finally {
			logger.detachAppender(logs);
		}

		HoNetworkVouchers vouchers = new HoNetworkVouchers(voucherRepository, useRepository, holds);
		Map<String, Object> all = tx(() -> vouchers.page(null, null, null, null, null));
		Map<String, Map<String, Object>> byNumber = new java.util.HashMap<>();
		for (Map<String, Object> row : (List<Map<String, Object>>) all.get("content")) {
			byNumber.put((String) row.get("voucherNumber"), row);
		}
		Map<String, Object> over = byNumber.get(VOUCHER);
		assertEquals(-7.0, over.get("rest"), "30 less 25 used at D unchecked, less 12 confirmed at B: not capped");
		assertEquals(7.0, over.get("overUsedAmount"));
		assertEquals("OVER_USED", over.get("displayStatus"));
		assertEquals("OPEN", over.get("status"), "the stored status untouched");
		assertEquals("USED_UP", byNumber.get("VOU-STORE-D-202612-000002").get("displayStatus"));
		assertEquals(0.0, byNumber.get("VOU-STORE-D-202612-000002").get("rest"));
		assertEquals("CLOSED", byNumber.get("VOU-STORE-D-202612-000003").get("displayStatus"));
		assertEquals("OPEN", byNumber.get("VOU-STORE-B-202612-000001").get("displayStatus"));

		for (String view : new String[] { "OVER_USED", "used_up", "CLOSED", "OPEN" }) {
			Map<String, Object> filtered = tx(() -> vouchers.page(null, view, null, 0, 20));
			assertEquals(1L, filtered.get("totalElements"), view);
		}
		assertEquals(VOUCHER, ((List<Map<String, Object>>) tx(() -> vouchers.page(null, "OVER_USED", null, 0, 20))
				.get("content")).get(0).get("voucherNumber"));
		assertEquals(0L, tx(() -> vouchers.page(null, "SOMETHING", null, 0, 20)).get("totalElements"));
		Map<String, Object> summary = (Map<String, Object>) all.get("summary");
		assertEquals(1L, summary.get("overUsedVouchers"));
		assertEquals(1L, summary.get("openVouchers"), "B's voucher only: something left on it");
	}

	@Test
	@DisplayName("3g, Bons du réseau: each voucher's rest after the holds and confirmed uses, its uses, the filters, the"
			+ " tiles; the API needs read:admin-headoffice-vouchers")
	@SuppressWarnings("unchecked")
	void networkVouchersPage() {
		pushed(b, "RET-202612-000002", "VOU-STORE-B-202612-000001", 20.0);
		hold(b, VOUCHER, SALE_B, 12.0);
		hold(c, VOUCHER, "STORE-C261213001", 5.0);
		assertTrue(receive(b, ticket(SALE_B, payment("RETURN_VOUCHER", 12.0, VOUCHER, "STORE-D"))).isAccepted());
		HoNetworkVouchers vouchers = new HoNetworkVouchers(voucherRepository, useRepository, holds);

		Map<String, Object> all = tx(() -> vouchers.page(null, null, null, null, null));
		assertEquals(2L, all.get("totalElements"));
		assertEquals(HoNetworkVouchers.DEFAULT_SIZE, all.get("size"));
		List<Map<String, Object>> rows = (List<Map<String, Object>>) all.get("content");
		Map<String, Object> dRow = rows.stream().filter(r -> VOUCHER.equals(r.get("voucherNumber"))).findFirst().get();
		assertEquals("STORE-D", dRow.get("storeCode"));
		assertEquals("Magasin D", dRow.get("storeName"));
		assertEquals("RET-202612-000001", dRow.get("returnNumber"));
		assertEquals(30.0, dRow.get("amount"));
		assertEquals(5.0, dRow.get("heldAmount"));
		assertEquals(12.0, dRow.get("confirmedAmount"));
		assertEquals(13.0, dRow.get("rest"), "30 less 12 confirmed and 5 held, as the head office answers the stores");
		assertEquals(ask(d, VOUCHER).getRest(), dRow.get("rest"));
		assertEquals("OPEN", dRow.get("status"));
		assertEquals("OPEN", dRow.get("displayStatus"));
		assertEquals(0.0, dRow.get("overUsedAmount"));
		List<Map<String, Object>> uses = (List<Map<String, Object>>) dRow.get("uses");
		assertEquals(Arrays.asList("STORE-B", "STORE-C"), Arrays.asList(uses.get(0).get("storeCode"), uses.get(1).get("storeCode")));
		assertEquals(Arrays.asList(HoVoucherUse.CONFIRMED, HoVoucherUse.HOLD),
				Arrays.asList(uses.get(0).get("status"), uses.get(1).get("status")));
		assertEquals(SALE_B, uses.get(0).get("salesNumber"));
		assertNotNull(uses.get(0).get("confirmedAt"));
		Map<String, Object> bRow = rows.stream().filter(r -> !VOUCHER.equals(r.get("voucherNumber"))).findFirst().get();
		assertEquals(20.0, bRow.get("rest"));
		assertTrue(((List<?>) bRow.get("uses")).isEmpty());

		assertEquals(1L, tx(() -> vouchers.page(d.getId(), null, null, 0, 20)).get("totalElements"), "the issuing store");
		assertEquals(1L, tx(() -> vouchers.page(null, null, "store-b", 0, 20)).get("totalElements"), "a part, any case");
		assertEquals(2L, tx(() -> vouchers.page(null, "open", null, 0, 20)).get("totalElements"));
		assertEquals(0L, tx(() -> vouchers.page(null, "CLOSED", null, 0, 20)).get("totalElements"));
		Map<String, Object> one = tx(() -> vouchers.page(null, null, null, 1, 1));
		assertEquals(1, ((List<?>) one.get("content")).size());
		assertEquals(2L, one.get("totalElements"));
		assertEquals(HoNetworkVouchers.MAX_SIZE, tx(() -> vouchers.page(null, null, null, 0, 5000)).get("size"));

		Map<String, Object> summary = (Map<String, Object>) all.get("summary");
		assertEquals(2L, summary.get("openVouchers"));
		assertEquals(0L, summary.get("overUsedVouchers"));
		assertEquals(1L, summary.get("heldUses"));
		assertEquals(1L, summary.get("confirmedUses"));
		assertEquals(0, summary.get("unconfirmedHolds"));
		clock = NOW.plusHours(25);
		assertEquals(1, ((Map<String, Object>) tx(() -> vouchers.page(null, null, null, 0, 20)).get("summary"))
				.get("unconfirmedHolds"), "C's hold, never confirmed");

		java.util.Set<String> granted = new java.util.HashSet<>();
		com.digithink.zsretail.headoffice.controller.HoNetworkVouchersAPI api = new com.digithink.zsretail.headoffice.controller.HoNetworkVouchersAPI(
				vouchers, new CurrentUserProvider() {
					@Override
					public boolean currentUserHasPermission(String permissionKey) {
						return granted.contains(permissionKey);
					}

					@Override
					public UserAccount getCurrentUser() {
						return null;
					}
				});
		ResponseEntity<?> refused = api.list(null, null, null, null, null);
		assertEquals(403, refused.getStatusCodeValue());
		assertEquals("VOUCHER_HOLDS_FORBIDDEN", ((Map<?, ?>) refused.getBody()).get("code"));
		assertEquals("read:admin-headoffice-vouchers",
				((Map<?, ?>) ((Map<?, ?>) refused.getBody()).get("params")).get("permission"));
		granted.add("read:admin-headoffice-vouchers");
		assertEquals(200, tx(() -> api.list(null, null, null, 0, 20)).getStatusCodeValue());
	}

	@Test
	@DisplayName("No sales push: B cannot hold or read D's voucher (409 NO_SALES_PUSH); D's own voucher read; pushing: OK")
	void noSalesPushRefused() {
		b = update(b, s -> s.setReportedSalesUpstreams(""));
		assertTrue(b.isWithoutSalesPush());
		assertTrue(b.isForeignVouchersWithoutSalesPush());
		ForeignReturnRefusal refused = assertThrows(ForeignReturnRefusal.class, () -> hold(b, VOUCHER, SALE_B, 5.0));
		assertEquals(409, refused.getStatus());
		assertEquals(HoForeignVouchersService.NO_SALES_PUSH, refused.getCode());
		assertEquals(HoForeignVouchersService.NO_SALES_PUSH,
				assertThrows(ForeignReturnRefusal.class, () -> ask(b, VOUCHER)).getCode());

		d = update(d, s -> s.setReportedSalesUpstreams("ERP"));
		assertEquals(30.0, ask(d, VOUCHER).getRest(), "its own voucher read");
		assertEquals(HoForeignVouchersService.NO_SALES_PUSH,
				assertThrows(ForeignReturnRefusal.class, () -> hold(d, VOUCHER, "STORE-D261213001", 5.0)).getCode(),
				"its own voucher not held: the store goes on leniently (VOUCHER_NOT_CHECKED)");
		assertTrue(uses().isEmpty());

		b = update(b, s -> s.setReportedSalesUpstreams("ERP,HEAD_OFFICE"));
		assertFalse(b.isForeignVouchersWithoutSalesPush());
		assertEquals(25.0, hold(b, VOUCHER, SALE_B, 5.0).getRest());
		// unknown (null: nothing reported yet) is not refused
		c = update(c, s -> s.setReportedSalesUpstreams(null));
		assertFalse(c.isWithoutSalesPush());
		// the flag needs the switch on
		b = update(b, s -> {
			s.setReportedSalesUpstreams("");
			s.setForeignVouchers(false);
		});
		assertFalse(b.isForeignVouchersWithoutSalesPush());
	}

	@Test
	@DisplayName("Switches off with open holds: B off still confirms its hold; D off: new holds refused, B's confirmed use"
			+ " still copied down and announced to D")
	void switchesOffWithOpenHolds() throws Exception {
		hold(b, VOUCHER, SALE_B, 12.0);
		hold(c, VOUCHER, "STORE-C261213001", 5.0);
		b = update(b, s -> s.setForeignVouchers(false));
		d = update(d, s -> s.setForeignVouchers(false));

		assertEquals(HoForeignVouchersService.STORE_OFF,
				assertThrows(ForeignReturnRefusal.class, () -> hold(b, VOUCHER, "STORE-B261213002", 1.0)).getCode());
		assertEquals(HoForeignVouchersService.ISSUER_OFF,
				assertThrows(ForeignReturnRefusal.class, () -> hold(c, VOUCHER, "STORE-C261213002", 1.0)).getCode());
		// C may still release its open hold
		tx(() -> service.release(c, VOUCHER, new VoucherUseRequestDTO("STORE-C261213001", 5.0)));

		// B's copy (the store sends the voucher fields whatever its switch): confirmed, copied down to D
		receive(b, ticket(SALE_B, payment("RETURN_VOUCHER", 12.0, VOUCHER, "STORE-D")));
		HoVoucherUse use = uses().get(0);
		assertEquals(HoVoucherUse.CONFIRMED, use.getStatus());
		assertEquals(1, changes().size());

		// D, its switch off, is told a use waits for it; B and C are told nothing
		HeadOfficeHeartbeatAPI api = new HeadOfficeHeartbeatAPI(new StoreService() {
			@Override
			public void recordContact(Long id, com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO heartbeat,
					LocalDateTime when) {
				// no contact row in this test
			}
		});
		Field field = HeadOfficeHeartbeatAPI.class.getDeclaredField("copiesDownFeed");
		field.setAccessible(true);
		field.set(api, feed);
		HeadOfficeHeartbeatAnswerDTO toD = tx(() -> api.heartbeat(d, null));
		assertFalse(toD.getForeignVouchers());
		assertEquals(changes().get(0).getChangeVersion(), toD.getVoucherUsesVersion());
		assertNull(toD.getItemDiscountsVersion()); // 3.12.0: none until a discount per item is written
		tx(() -> {
			feed.lockSequence(DataDomain.ITEM_DISCOUNTS);
			return null;
		});
		assertNull(tx(() -> api.heartbeat(d, null)).getItemDiscountsVersion());
		tx(() -> {
			feed.recordChanges(DataDomain.ITEM_DISCOUNTS, java.util.Arrays.asList("A", "B"), StoreTargets.all());
			return null;
		});
		assertEquals(2L, tx(() -> api.heartbeat(d, null)).getItemDiscountsVersion());
		assertNull(tx(() -> api.heartbeat(c, null)).getVoucherUsesVersion());
		assertNull(tx(() -> api.heartbeat(b, null)).getVoucherUsesVersion());
	}
}
