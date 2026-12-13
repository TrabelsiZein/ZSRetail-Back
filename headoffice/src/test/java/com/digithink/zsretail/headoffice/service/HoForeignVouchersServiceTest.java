package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.VoucherCopyDTO;
import com.digithink.zsretail.core.link.dto.VoucherSnapshotDTO;
import com.digithink.zsretail.core.link.dto.VoucherUseRequestDTO;
import com.digithink.zsretail.headoffice.controller.HeadOfficeForeignVouchersAPI;
import com.digithink.zsretail.headoffice.model.HoVoucher;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.7.0, exchange step 3, part 3c: the head office's voucher registry and its three live calls, over H2 (MSSQLServer
 * mode, Hibernate, no Spring context) with the real repositories, their JPQL and the voucher row's lock, and the real
 * SalesCopyReceiver (the push's upsert) filling the registry. Store D issues the vouchers, B and C take part and use
 * them, E does not take part. Clock: 2026-12-13 10:00; D's last heartbeat a minute before.
 */
class HoForeignVouchersServiceTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 13, 10, 0);
	private static final LocalDate EXPIRY = LocalDate.of(2027, 1, 12);
	private static final String VOUCHER = "VOU-STORE-D-202612-000001";
	private static final String OLD_NUMBER = "VOU-202612-000001";

	private static SessionFactory sessions;

	private Session session;
	private HoForeignVouchersService service;
	private HoVoucherRegistry registry;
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
						"jdbc:h2:mem:hoforeignvouchers;DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=20000")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	/** The service over one session's repositories (its transactions are the test's), the issuer offline after 360 s. */
	private static HoForeignVouchersService service(Session session) {
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		return new HoForeignVouchersService(repositories.getRepository(HoVoucherRepository.class),
				repositories.getRepository(HoVoucherUseRepository.class), repositories.getRepository(StoreRepository.class),
				HoForeignVouchersService.DEFAULT_ISSUER_OFFLINE_SECONDS, () -> NOW);
	}

	private static HoVoucherRegistry registry(JpaRepositoryFactory repositories) {
		return new HoVoucherRegistry(repositories.getRepository(HoVoucherRepository.class),
				repositories.getRepository(StoreRepository.class));
	}

	/** The push's receiver, as Spring makes it on a head office: with the registry (its optional field). */
	private static SalesCopyReceiver receiver(JpaRepositoryFactory repositories, HoVoucherRegistry registry) {
		SalesCopyReceiver receiver = new SalesCopyReceiver(repositories.getRepository(HoTicketRepository.class),
				repositories.getRepository(HoReturnRepository.class), repositories.getRepository(HoSessionRepository.class),
				repositories.getRepository(StoreRepository.class), TransactionOperations.withoutTransaction());
		try {
			Field field = SalesCopyReceiver.class.getDeclaredField("voucherRegistry");
			field.setAccessible(true);
			field.set(receiver, registry);
		} catch (ReflectiveOperationException failure) {
			throw new IllegalStateException(failure);
		}
		return receiver;
	}

	@BeforeEach
	void setUp() {
		session = sessions.openSession();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		service = service(session);
		registry = registry(repositories);
		receiver = receiver(repositories, registry);
		tx(() -> {
			for (String entity : new String[] { "HoVoucherUse", "HoVoucher", "HoReturnLine", "HoReturn", "Store" }) {
				session.createQuery("delete from " + entity).executeUpdate();
			}
			return null;
		});
		b = store("STORE-B", true, NOW.minusSeconds(30));
		c = store("STORE-C", true, NOW.minusSeconds(30));
		d = store("STORE-D", true, NOW.minusSeconds(60));
		e = store("STORE-E", false, NOW.minusSeconds(30));
		pushed(d, "RET-202612-000001", VOUCHER, 30.0, null);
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

	private Store store(String code, boolean takesPart, LocalDateTime lastContact) {
		return tx(() -> {
			Store store = new Store();
			store.setCode(code);
			store.setName("Magasin " + code.substring(6));
			store.setApiKeyHash("hash-" + code);
			store.setForeignVouchers(takesPart);
			store.setLastContact(lastContact);
			session.persist(store);
			return store;
		});
	}

	private void update(String hql, Object... params) {
		tx(() -> {
			org.hibernate.query.Query<?> query = session.createQuery(hql);
			for (int i = 0; i < params.length; i++) {
				query.setParameter("p" + i, params[i]);
			}
			return query.executeUpdate();
		});
	}

	/** A return copy with a voucher, as the push sends it. */
	private static ReturnCopyDTO voucherReturn(String returnNumber, String voucherNumber, Double amount, Double used) {
		ReturnCopyDTO copy = new ReturnCopyDTO();
		copy.setReturnNumber(returnNumber);
		copy.setReturnDate(NOW.minusDays(1));
		copy.setStatus("COMPLETED");
		copy.setVoucherNumber(voucherNumber);
		copy.setVoucherAmount(amount);
		copy.setVoucherExpiryDate(EXPIRY);
		copy.setVoucherUsedAmount(used);
		return copy;
	}

	private void pushed(Store store, String returnNumber, String voucherNumber, Double amount, Double used) {
		pushed(store, voucherReturn(returnNumber, voucherNumber, amount, used));
	}

	private void pushed(Store store, ReturnCopyDTO copy) {
		tx(() -> {
			receiver.saveReturn(store, copy);
			return null;
		});
	}

	private HoVoucher row(Store store, String number) {
		return tx(() -> session.createQuery("from HoVoucher v where v.store.id = :s and v.voucherNumber = :n", HoVoucher.class)
				.setParameter("s", store.getId()).setParameter("n", number).uniqueResult());
	}

	private long count(String entity) {
		return tx(() -> session.createQuery("select count(x) from " + entity + " x", Long.class).uniqueResult());
	}

	private ForeignVoucherDTO ask(Store asking, String number) {
		return tx(() -> service.voucher(asking, number));
	}

	private ForeignVoucherDTO hold(Store asking, String number, String sale, Double amount) {
		return tx(() -> service.hold(asking, number, new VoucherUseRequestDTO(sale, amount)));
	}

	private ForeignVoucherDTO release(Store asking, String number, String sale) {
		return tx(() -> service.release(asking, number, new VoucherUseRequestDTO(sale, null)));
	}

	private ForeignReturnRefusal refused(Supplier<?> call) {
		return assertThrows(ForeignReturnRefusal.class, () -> tx(call));
	}

	private static VoucherCopyDTO snapshotted(String number, double amount, double used, LocalDateTime made) {
		VoucherCopyDTO copy = new VoucherCopyDTO();
		copy.setVoucherNumber(number);
		copy.setReturnNumber("RET-" + number.substring(number.length() - 6));
		copy.setVoucherDate(made);
		copy.setAmount(amount);
		copy.setUsedAmount(used);
		copy.setExpiryDate(EXPIRY);
		copy.setStatus("PENDING");
		return copy;
	}

	// ─── Filled from the return copies ───────────────────────────────

	@Test
	@DisplayName("A pushed return copy with a voucher makes its row (RETURN_COPY, OPEN, used unknown); later copies update it")
	void fromReturnCopy() {
		HoVoucher made = row(d, VOUCHER);
		assertEquals(HoVoucher.FROM_RETURN_COPY, made.getSource());
		assertEquals(HoVoucher.OPEN, made.getStatus());
		assertEquals("RET-202612-000001", made.getReturnNumber());
		assertEquals(30.0, made.getAmount());
		assertNull(made.getUsedAmount());
		assertEquals(EXPIRY, made.getExpiryDate());
		assertEquals(NOW.minusDays(1), made.getVoucherDate());

		pushed(d, "RET-202612-000001", VOUCHER, 30.0, 12.5);
		assertEquals(12.5, row(d, VOUCHER).getUsedAmount());
		assertEquals(HoVoucher.OPEN, row(d, VOUCHER).getStatus());
		assertEquals(1, count("HoVoucher"));

		// Sent again without the used amount (the switch turned off since): what is known is kept
		pushed(d, "RET-202612-000001", VOUCHER, 30.0, null);
		assertEquals(12.5, row(d, VOUCHER).getUsedAmount());
		assertEquals(HoVoucher.OPEN, row(d, VOUCHER).getStatus());
	}

	@Test
	@DisplayName("Used up, given up or cancelled: the row is CLOSED, and a copy without the used amount never reopens it")
	void closedFromReturnCopy() {
		pushed(d, "RET-202612-000001", VOUCHER, 30.0, 30.0);
		assertEquals(HoVoucher.CLOSED, row(d, VOUCHER).getStatus());
		pushed(d, "RET-202612-000001", VOUCHER, 30.0, null);
		assertEquals(HoVoucher.CLOSED, row(d, VOUCHER).getStatus());

		ReturnCopyDTO forfeited = voucherReturn("RET-202612-000002", "VOU-STORE-D-202612-000002", 20.0, 5.0);
		forfeited.setVoucherForfeitedAmount(15.0);
		pushed(d, forfeited);
		assertEquals(HoVoucher.CLOSED, row(d, "VOU-STORE-D-202612-000002").getStatus());
		assertEquals(15.0, row(d, "VOU-STORE-D-202612-000002").getForfeitedAmount());

		ReturnCopyDTO cancelled = voucherReturn("RET-202612-000003", "VOU-STORE-D-202612-000003", 20.0, null);
		cancelled.setStatus("CANCELLED");
		pushed(d, cancelled);
		assertEquals(HoVoucher.CLOSED, row(d, "VOU-STORE-D-202612-000003").getStatus());
	}

	@Test
	@DisplayName("A return without a voucher adds nothing to the registry; the same number in two stores is two rows")
	void returnWithoutVoucher() {
		pushed(d, voucherReturn("RET-202612-000009", null, null, null));
		assertEquals(1, count("HoVoucher"));
		pushed(b, "RET-202612-000001", VOUCHER, 30.0, null);
		assertEquals(2, count("HoVoucher"));
	}

	// ─── Filled from a store's snapshot ──────────────────────────────

	@Test
	@DisplayName("A snapshot updates and adds its vouchers, closes the store's older OPEN ones it does not name, keeps the newer"
			+ " and other stores'")
	void fromSnapshot() {
		LocalDateTime takenAt = NOW.minusMinutes(5);
		// D: one LOADED of before, not in the snapshot (used up at the store); one made after the snapshot was taken
		pushed(d, voucherReturn("RET-202611-000007", "VOU-202611-000007", 10.0, null));
		ReturnCopyDTO newer = voucherReturn("RET-202612-000004", "VOU-STORE-D-202612-000004", 8.0, null);
		newer.setReturnDate(NOW.minusMinutes(1));
		pushed(d, newer);
		pushed(b, "RET-202612-000001", OLD_NUMBER, 9.0, null);

		VoucherSnapshotDTO snapshot = new VoucherSnapshotDTO();
		snapshot.setTakenAt(takenAt);
		snapshot.getVouchers().add(snapshotted(VOUCHER, 30.0, 4.0, NOW.minusDays(1)));
		snapshot.getVouchers().add(snapshotted("VOU-202610-000003", 50.0, 0.0, NOW.minusDays(60)));
		VoucherSnapshotDTO.Answer answer = tx(() -> registry.fromSnapshot(d, snapshot));

		assertEquals(2, answer.getReceived());
		assertEquals(1, answer.getClosed());
		assertEquals(4.0, row(d, VOUCHER).getUsedAmount());
		assertEquals(HoVoucher.OPEN, row(d, VOUCHER).getStatus());
		assertEquals(HoVoucher.FROM_RETURN_COPY, row(d, VOUCHER).getSource());
		assertEquals(HoVoucher.FROM_SNAPSHOT, row(d, "VOU-202610-000003").getSource());
		assertEquals(HoVoucher.OPEN, row(d, "VOU-202610-000003").getStatus());
		assertEquals(HoVoucher.CLOSED, row(d, "VOU-202611-000007").getStatus());
		assertEquals(HoVoucher.OPEN, row(d, "VOU-STORE-D-202612-000004").getStatus());
		assertEquals(HoVoucher.OPEN, row(b, OLD_NUMBER).getStatus());

		// Sent again (the acknowledgement lost): the same rows, nothing more closed
		VoucherSnapshotDTO.Answer again = tx(() -> registry.fromSnapshot(d, snapshot));
		assertEquals(2, again.getReceived());
		assertEquals(0, again.getClosed());
		assertEquals(5, count("HoVoucher"));
	}

	@Test
	@DisplayName("A snapshot without its time is refused (400 through the API); a used-up voucher in it is CLOSED")
	void snapshotChecks() {
		assertThrows(IllegalArgumentException.class, () -> tx(() -> registry.fromSnapshot(d, new VoucherSnapshotDTO())));
		HeadOfficeForeignVouchersAPI api = new HeadOfficeForeignVouchersAPI(service, registry);
		assertEquals(400, tx(() -> api.snapshot(d, new VoucherSnapshotDTO())).getStatusCodeValue());

		VoucherSnapshotDTO snapshot = new VoucherSnapshotDTO();
		snapshot.setTakenAt(NOW);
		snapshot.getVouchers().add(snapshotted(VOUCHER, 30.0, 30.0, NOW.minusDays(1)));
		ResponseEntity<?> answer = tx(() -> api.snapshot(d, snapshot));
		assertEquals(200, answer.getStatusCodeValue());
		assertEquals(HoVoucher.CLOSED, row(d, VOUCHER).getStatus());
	}

	// ─── GET /ho/vouchers/{number} ───────────────────────────────────

	@Test
	@DisplayName("Another store taking part reads the voucher: its store, what is left, expiry and status")
	void voucherFound() {
		pushed(d, "RET-202612-000001", VOUCHER, 30.0, 7.5);
		ForeignVoucherDTO found = ask(c, VOUCHER);
		assertEquals(VOUCHER, found.getVoucherNumber());
		assertEquals("STORE-D", found.getStoreCode());
		assertEquals("Magasin D", found.getStoreName());
		assertEquals(22.5, found.getRest());
		assertEquals(0.0, found.getHeldAmount());
		assertEquals(EXPIRY, found.getExpiryDate());
		assertEquals(HoVoucher.OPEN, found.getStatus());
		assertNull(found.getUseStatus());
		assertEquals(22.5, ask(c, "  " + VOUCHER + " ").getRest());
	}

	@Test
	@DisplayName("Refused: the asking store not taking part (403), an unknown number (404), a number of a known store not here"
			+ " yet (404 NOT_ARRIVED)")
	void notFoundRefusals() {
		ForeignReturnRefusal off = refused(() -> service.voucher(e, VOUCHER));
		assertEquals(403, off.getStatus());
		assertEquals(HoForeignVouchersService.STORE_OFF, off.getCode());

		ForeignReturnRefusal unknown = refused(() -> service.voucher(c, "VOU-202612-999999"));
		assertEquals(404, unknown.getStatus());
		assertEquals(HoForeignVouchersService.UNKNOWN, unknown.getCode());
		assertEquals(HoForeignVouchersService.UNKNOWN,
				refused(() -> service.voucher(c, "VOU-NOWHERE-202612-000001")).getCode());
		assertEquals(HoForeignVouchersService.UNKNOWN, refused(() -> service.voucher(c, "  ")).getCode());

		ForeignReturnRefusal notArrived = refused(() -> service.voucher(c, "VOU-STORE-B-202612-000003"));
		assertEquals(404, notArrived.getStatus());
		assertEquals(HoForeignVouchersService.NOT_ARRIVED, notArrived.getCode());
		assertEquals("STORE-B", notArrived.getParams().get("storeCode"));
	}

	@Test
	@DisplayName("The same number open in two stores is ambiguous (409, both stores named, none picked); one open of two is it")
	void ambiguous() {
		pushed(b, "RET-202612-000001", OLD_NUMBER, 9.0, null);
		pushed(d, "RET-202612-000005", OLD_NUMBER, 23.8, null);
		ForeignReturnRefusal both = refused(() -> service.voucher(c, OLD_NUMBER));
		assertEquals(409, both.getStatus());
		assertEquals(HoForeignVouchersService.AMBIGUOUS, both.getCode());
		assertEquals(Arrays.asList("STORE-B", "STORE-D"), both.getParams().get("stores"));
		// Asked by one of the two stores: still ambiguous (never a pick)
		assertEquals(HoForeignVouchersService.AMBIGUOUS, refused(() -> service.voucher(b, OLD_NUMBER)).getCode());

		pushed(b, "RET-202612-000001", OLD_NUMBER, 9.0, 9.0); // B's used up: closed
		assertEquals("STORE-D", ask(c, OLD_NUMBER).getStoreCode());
	}

	@Test
	@DisplayName("Refused: the issuing store not taking part (403), offline for two heartbeats (409; not for its own voucher)")
	void issuerRefusals() {
		pushed(e, "RET-202612-000001", "VOU-202612-000077", 10.0, null);
		ForeignReturnRefusal issuerOff = refused(() -> service.voucher(c, "VOU-202612-000077"));
		assertEquals(403, issuerOff.getStatus());
		assertEquals(HoForeignVouchersService.ISSUER_OFF, issuerOff.getCode());
		assertEquals("STORE-E", issuerOff.getParams().get("storeCode"));

		update("update Store s set s.lastContact = :p0 where s.id = :p1", NOW.minusSeconds(361), d.getId());
		ForeignReturnRefusal offline = refused(() -> service.voucher(c, VOUCHER));
		assertEquals(409, offline.getStatus());
		assertEquals(HoForeignVouchersService.ISSUER_OFFLINE, offline.getCode());
		assertEquals(NOW.minusSeconds(361).toString(), offline.getParams().get("lastContact"));
		assertEquals(30.0, ask(d, VOUCHER).getRest()); // its own voucher: no issuer check

		update("update Store s set s.lastContact = :p0 where s.id = :p1", NOW.minusSeconds(360), d.getId());
		assertEquals(30.0, ask(c, VOUCHER).getRest());

		update("update Store s set s.lastContact = null where s.id = :p0", d.getId());
		assertEquals(HoForeignVouchersService.ISSUER_OFFLINE, refused(() -> service.voucher(c, VOUCHER)).getCode());
	}

	@Test
	@DisplayName("Refused: expired (409), nothing left (409), whether used at the store or held through the head office")
	void voucherRefusals() {
		update("update HoVoucher v set v.expiryDate = :p0", NOW.toLocalDate().minusDays(1));
		ForeignReturnRefusal expired = refused(() -> service.voucher(c, VOUCHER));
		assertEquals(409, expired.getStatus());
		assertEquals(HoForeignVouchersService.EXPIRED, expired.getCode());
		update("update HoVoucher v set v.expiryDate = :p0", NOW.toLocalDate());
		assertEquals(30.0, ask(c, VOUCHER).getRest()); // its last day: still valid

		hold(c, VOUCHER, "S-C-1", 30.0);
		ForeignReturnRefusal heldUp = refused(() -> service.voucher(b, VOUCHER));
		assertEquals(409, heldUp.getStatus());
		assertEquals(HoForeignVouchersService.USED_UP, heldUp.getCode());
		release(c, VOUCHER, "S-C-1");

		pushed(d, "RET-202612-000001", VOUCHER, 30.0, 30.0);
		assertEquals(HoForeignVouchersService.USED_UP, refused(() -> service.voucher(c, VOUCHER)).getCode());
	}

	// ─── POST /ho/vouchers/{number}/hold and /release ────────────────

	@Test
	@DisplayName("A hold takes the amount for the sale; sent again with the same key, the same hold (one row)")
	void holdRepeated() {
		ForeignVoucherDTO held = hold(c, VOUCHER, "S-C-1", 10.0);
		assertEquals(HoVoucherUse.HOLD, held.getUseStatus());
		assertEquals("S-C-1", held.getSalesNumber());
		assertEquals(10.0, held.getUseAmount());
		assertEquals(20.0, held.getRest());
		assertEquals(10.0, held.getHeldAmount());

		ForeignVoucherDTO again = hold(c, VOUCHER, "S-C-1", 10.0);
		assertEquals(HoVoucherUse.HOLD, again.getUseStatus());
		assertEquals(20.0, again.getRest());
		assertEquals(1, count("HoVoucherUse"));

		ForeignVoucherDTO read = ask(b, VOUCHER);
		assertEquals(10.0, read.getHeldAmount());
		assertEquals(20.0, read.getRest());
	}

	@Test
	@DisplayName("The same sale holding another amount replaces its hold; never more than what is left (409 OVER)")
	void holdChangedAndOver() {
		hold(c, VOUCHER, "S-C-1", 10.0);
		ForeignVoucherDTO changed = hold(c, VOUCHER, "S-C-1", 25.0);
		assertEquals(25.0, changed.getUseAmount());
		assertEquals(5.0, changed.getRest());
		assertEquals(1, count("HoVoucherUse"));

		ForeignReturnRefusal over = refused(() -> service.hold(b, VOUCHER, new VoucherUseRequestDTO("S-B-1", 5.001)));
		assertEquals(409, over.getStatus());
		assertEquals(HoForeignVouchersService.OVER, over.getCode());
		assertEquals(5.0, over.getParams().get("rest"));
		assertEquals(5.001, over.getParams().get("requested"));
		assertEquals(0.0, hold(b, VOUCHER, "S-B-1", 5.0).getRest());
		assertEquals(2, count("HoVoucherUse"));

		// Its own sale may take the whole of its hold again, not more
		assertEquals(0.0, hold(c, VOUCHER, "S-C-1", 25.0).getRest());
		assertEquals(HoForeignVouchersService.OVER,
				refused(() -> service.hold(c, VOUCHER, new VoucherUseRequestDTO("S-C-1", 25.5))).getCode());
	}

	@Test
	@DisplayName("A hold without its sale number or a positive amount is refused (400), as is a hold of a store not taking part")
	void holdInvalid() {
		assertEquals(400, refused(() -> service.hold(c, VOUCHER, new VoucherUseRequestDTO(" ", 5.0))).getStatus());
		assertEquals(HoForeignVouchersService.INVALID,
				refused(() -> service.hold(c, VOUCHER, new VoucherUseRequestDTO("S-C-1", 0.0))).getCode());
		assertEquals(HoForeignVouchersService.INVALID,
				refused(() -> service.hold(c, VOUCHER, new VoucherUseRequestDTO("S-C-1", null))).getCode());
		assertEquals(HoForeignVouchersService.INVALID, refused(() -> service.hold(c, VOUCHER, null)).getCode());
		assertEquals(HoForeignVouchersService.STORE_OFF,
				refused(() -> service.hold(e, VOUCHER, new VoucherUseRequestDTO("S-E-1", 5.0))).getCode());
		assertEquals(HoForeignVouchersService.UNKNOWN,
				refused(() -> service.hold(c, "VOU-202612-999999", new VoucherUseRequestDTO("S-C-1", 5.0))).getCode());
		assertEquals(0, count("HoVoucherUse"));
	}

	@Test
	@DisplayName("A release gives the hold back; repeated, no change; nothing held: NONE; held again after, the same row")
	void release() {
		hold(c, VOUCHER, "S-C-1", 10.0);
		ForeignVoucherDTO released = release(c, VOUCHER, "S-C-1");
		assertEquals(HoVoucherUse.RELEASED, released.getUseStatus());
		assertEquals(30.0, released.getRest());
		assertEquals(0.0, released.getHeldAmount());

		ForeignVoucherDTO again = release(c, VOUCHER, "S-C-1");
		assertEquals(HoVoucherUse.RELEASED, again.getUseStatus());
		assertEquals(30.0, again.getRest());

		assertEquals(HoForeignVouchersService.NONE, release(c, VOUCHER, "S-C-9").getUseStatus());
		assertEquals(HoForeignVouchersService.NONE, release(b, VOUCHER, "S-C-1").getUseStatus()); // another store's key
		assertEquals(HoForeignVouchersService.INVALID, refused(() -> service.release(c, VOUCHER, null)).getCode());

		ForeignVoucherDTO heldAgain = hold(c, VOUCHER, "S-C-1", 12.0);
		assertEquals(HoVoucherUse.HOLD, heldAgain.getUseStatus());
		assertEquals(18.0, heldAgain.getRest());
		assertEquals(1, count("HoVoucherUse"));
		HoVoucherUse use = tx(() -> session.createQuery("from HoVoucherUse", HoVoucherUse.class).uniqueResult());
		assertNull(use.getReleasedAt());
	}

	@Test
	@DisplayName("A confirmed use is never released or changed (409 USE_CONFIRMED); the same hold sent again answers it")
	void confirmedUse() {
		hold(c, VOUCHER, "S-C-1", 10.0);
		update("update HoVoucherUse u set u.status = :p0", HoVoucherUse.CONFIRMED);
		ForeignReturnRefusal released = refused(() -> service.release(c, VOUCHER, new VoucherUseRequestDTO("S-C-1", null)));
		assertEquals(409, released.getStatus());
		assertEquals(HoForeignVouchersService.USE_CONFIRMED, released.getCode());
		assertEquals(HoForeignVouchersService.USE_CONFIRMED,
				refused(() -> service.hold(c, VOUCHER, new VoucherUseRequestDTO("S-C-1", 15.0))).getCode());
		assertEquals(HoVoucherUse.CONFIRMED, hold(c, VOUCHER, "S-C-1", 10.0).getUseStatus());
		assertEquals(20.0, ask(b, VOUCHER).getRest());
	}

	@Test
	@DisplayName("The API answers 200 with the voucher, the refusal's status with {error, code, params}")
	void apiAnswers() {
		HeadOfficeForeignVouchersAPI api = new HeadOfficeForeignVouchersAPI(service, registry);
		assertEquals(200, tx(() -> api.voucher(c, VOUCHER)).getStatusCodeValue());
		ResponseEntity<?> unknown = tx(() -> api.voucher(c, "VOU-202612-999999"));
		assertEquals(404, unknown.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) unknown.getBody();
		assertEquals(HoForeignVouchersService.UNKNOWN, body.get("code"));
		assertTrue(body.containsKey("error") && body.containsKey("params"), body.toString());
		assertEquals(200, tx(() -> api.hold(c, VOUCHER, new VoucherUseRequestDTO("S-C-1", 5.0))).getStatusCodeValue());
		assertEquals(409, tx(() -> api.hold(b, VOUCHER, new VoucherUseRequestDTO("S-B-1", 26.0))).getStatusCodeValue());
		assertEquals(400, tx(() -> api.hold(c, VOUCHER, null)).getStatusCodeValue());
		assertEquals(200, tx(() -> api.release(c, VOUCHER, new VoucherUseRequestDTO("S-C-1", null))).getStatusCodeValue());
		assertEquals(403, tx(() -> api.voucher(e, VOUCHER)).getStatusCodeValue());
	}

	// ─── Two holds at the same time on one voucher ───────────────────

	/** One hold in its own session and transaction; {@code locked} counted down once held, then a pause before commit. */
	private static String concurrentHold(Store asking, String sale, double amount, CountDownLatch locked, long pauseMs) {
		try (Session s = sessions.openSession()) {
			HoForeignVouchersService own = service(s);
			s.beginTransaction();
			try {
				ForeignVoucherDTO held = own.hold(asking, VOUCHER, new VoucherUseRequestDTO(sale, amount));
				s.flush();
				if (locked != null) {
					locked.countDown();
				}
				Thread.sleep(pauseMs);
				s.getTransaction().commit();
				return held.getUseStatus() + " " + held.getRest();
			} catch (ForeignReturnRefusal refusal) {
				s.getTransaction().rollback();
				return refusal.getCode() + " " + refusal.getParams().get("rest");
			} catch (InterruptedException interrupted) {
				s.getTransaction().rollback();
				throw new IllegalStateException(interrupted);
			}
		}
	}

	private List<String> twoAtOnce(Store first, double firstAmount, Store second, double secondAmount) throws Exception {
		CountDownLatch firstLocked = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<String> one = pool.submit(() -> concurrentHold(first, "S-1", firstAmount, firstLocked, 800));
			assertTrue(firstLocked.await(20, TimeUnit.SECONDS), "the first holds the voucher's lock");
			long started = System.nanoTime();
			Future<String> two = pool.submit(() -> concurrentHold(second, "S-2", secondAmount, null, 0));
			List<String> outcomes = new ArrayList<>();
			outcomes.add(one.get(30, TimeUnit.SECONDS));
			outcomes.add(two.get(30, TimeUnit.SECONDS));
			long waitedMs = (System.nanoTime() - started) / 1_000_000;
			assertTrue(waitedMs >= 500, "the second waited for the first's commit (" + waitedMs + " ms)");
			return outcomes;
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	@DisplayName("B and C hold 20 of the 30 at the same time: the second waits on the voucher's lock, counts the first, and is"
			+ " refused (409 OVER, 10 left); one hold saved")
	void twoHoldsAtOnce() throws Exception {
		List<String> outcomes = twoAtOnce(c, 20.0, b, 20.0);
		assertEquals("[" + HoVoucherUse.HOLD + " 10.0, " + HoForeignVouchersService.OVER + " 10.0]", outcomes.toString());
		assertEquals(1, count("HoVoucherUse"));
		assertEquals(10.0, ask(b, VOUCHER).getRest());
	}

	@Test
	@DisplayName("B and C hold 20 and 10 of the 30 at the same time: both held, nothing left")
	void twoHoldsAtOnceBothFit() throws Exception {
		List<String> outcomes = twoAtOnce(c, 20.0, b, 10.0);
		assertEquals("[" + HoVoucherUse.HOLD + " 10.0, " + HoVoucherUse.HOLD + " 0.0]", outcomes.toString());
		assertEquals(2, count("HoVoucherUse"));
		assertEquals(HoForeignVouchersService.USED_UP, refused(() -> service.voucher(b, VOUCHER)).getCode());
	}
}
