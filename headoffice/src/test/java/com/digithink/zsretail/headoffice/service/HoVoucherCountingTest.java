package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.LocalDateTime;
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
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.link.dto.ForeignVoucherDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.VoucherCopyDTO;
import com.digithink.zsretail.core.link.dto.VoucherSnapshotDTO;
import com.digithink.zsretail.core.link.dto.VoucherUseRequestDTO;
import com.digithink.zsretail.headoffice.model.HoVoucher;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.7.0, exchange step 3, parts 3d + 3e: how the head office counts a voucher's rest once the issuing store holds its own
 * vouchers. Decision 1: every use that went through a hold is counted from ho_voucher_use, the issuing store's included;
 * the issuing store reports only its uses not held here (used − checked); rest = amount − given up − unchecked own uses −
 * every store's holds and confirmed uses. Decision 2: a snapshot never closes a voucher other stores hold or have
 * confirmed. Same bed as HoForeignVouchersServiceTest (H2, real repositories and receiver), the registry as Spring makes
 * it (with the uses). Store D issues, B and C take part.
 */
class HoVoucherCountingTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 13, 10, 0);
	private static final LocalDate EXPIRY = LocalDate.of(2027, 1, 12);
	private static final String VOUCHER = "VOU-STORE-D-202612-000001";

	private static SessionFactory sessions;

	private Session session;
	private HoForeignVouchersService service;
	private HoVoucherRegistry registry;
	private SalesCopyReceiver receiver;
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
						"jdbc:h2:mem:hovouchercounting;DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=20000")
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
		service = new HoForeignVouchersService(repositories.getRepository(HoVoucherRepository.class),
				repositories.getRepository(HoVoucherUseRepository.class), repositories.getRepository(StoreRepository.class),
				HoForeignVouchersService.DEFAULT_ISSUER_OFFLINE_SECONDS, () -> NOW);
		registry = new HoVoucherRegistry(repositories.getRepository(HoVoucherRepository.class),
				repositories.getRepository(StoreRepository.class), repositories.getRepository(HoVoucherUseRepository.class));
		receiver = new SalesCopyReceiver(repositories.getRepository(HoTicketRepository.class),
				repositories.getRepository(HoReturnRepository.class), repositories.getRepository(HoSessionRepository.class),
				repositories.getRepository(StoreRepository.class), TransactionOperations.withoutTransaction());
		Field field = SalesCopyReceiver.class.getDeclaredField("voucherRegistry");
		field.setAccessible(true);
		field.set(receiver, registry);
		tx(() -> {
			for (String entity : new String[] { "HoVoucherUse", "HoVoucher", "HoReturnLine", "HoReturn", "Store" }) {
				session.createQuery("delete from " + entity).executeUpdate();
			}
			return null;
		});
		b = store("STORE-B");
		c = store("STORE-C");
		d = store("STORE-D");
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

	private void pushed(Store store, String returnNumber, String voucherNumber, Double amount, Double used) {
		ReturnCopyDTO copy = new ReturnCopyDTO();
		copy.setReturnNumber(returnNumber);
		copy.setReturnDate(NOW.minusDays(1));
		copy.setStatus("COMPLETED");
		copy.setVoucherNumber(voucherNumber);
		copy.setVoucherAmount(amount);
		copy.setVoucherExpiryDate(EXPIRY);
		copy.setVoucherUsedAmount(used);
		tx(() -> {
			receiver.saveReturn(store, copy);
			return null;
		});
	}

	private HoVoucher row(Store store, String number) {
		return tx(() -> session.createQuery("from HoVoucher v where v.store.id = :s and v.voucherNumber = :n", HoVoucher.class)
				.setParameter("s", store.getId()).setParameter("n", number).uniqueResult());
	}

	private ForeignVoucherDTO ask(Store asking, String number) {
		return tx(() -> service.voucher(asking, number));
	}

	private ForeignVoucherDTO hold(Store asking, String number, String sale, Double amount) {
		return tx(() -> service.hold(asking, number, new VoucherUseRequestDTO(sale, amount)));
	}

	@Test
	@DisplayName("The gap: the issuing store holds 10 of its own 30, another store asking right after gets 20")
	void issuerHoldCounted() {
		hold(d, VOUCHER, "STORE-D261213001", 10.0);
		assertEquals(20.0, ask(c, VOUCHER).getRest());
		assertEquals(10.0, ask(c, VOUCHER).getHeldAmount());
		// C cannot take more than the reduced rest
		assertEquals(HoForeignVouchersService.OVER, org.junit.jupiter.api.Assertions.assertThrows(
				ForeignReturnRefusal.class, () -> hold(c, VOUCHER, "STORE-C261213001", 25.0)).getCode());
		assertEquals(0.0, hold(c, VOUCHER, "STORE-C261213001", 20.0).getRest());
	}

	@Test
	@DisplayName("D's copy after its held use reports used − checked = 0: the use is counted once, from the hold")
	void noDoubleCount() {
		hold(d, VOUCHER, "STORE-D261213001", 10.0);
		pushed(d, "RET-202612-000001", VOUCHER, 30.0, 0.0); // used 10, checked 10
		assertEquals(20.0, ask(c, VOUCHER).getRest());

		// A later use at D not checked (head office offline at the time): 5 unchecked, counted from the copy
		pushed(d, "RET-202612-000001", VOUCHER, 30.0, 5.0);
		assertEquals(15.0, ask(b, VOUCHER).getRest());
		assertEquals(HoVoucher.OPEN, row(d, VOUCHER).getStatus());
	}

	@Test
	@DisplayName("Decision 2: a snapshot not naming a voucher C holds leaves it OPEN, the hold still counted; without uses"
			+ " elsewhere it is closed")
	void snapshotKeepsUsesElsewhere() {
		pushed(d, "RET-202612-000002", "VOU-STORE-D-202612-000002", 15.0, null);
		hold(c, VOUCHER, "STORE-C261213001", 12.0);
		hold(d, "VOU-STORE-D-202612-000002", "STORE-D261213002", 15.0); // D's own hold: no reason to keep it open

		VoucherSnapshotDTO snapshot = new VoucherSnapshotDTO();
		snapshot.setTakenAt(NOW.minusMinutes(1));
		VoucherCopyDTO other = new VoucherCopyDTO();
		other.setVoucherNumber("VOU-STORE-D-202612-000003");
		other.setReturnNumber("RET-202612-000003");
		other.setVoucherDate(NOW.minusDays(2));
		other.setAmount(8.0);
		other.setUsedAmount(0.0);
		other.setExpiryDate(EXPIRY);
		other.setStatus("PENDING");
		snapshot.getVouchers().add(other);
		VoucherSnapshotDTO.Answer answer = tx(() -> registry.fromSnapshot(d, snapshot));

		assertEquals(1, answer.getClosed());
		assertEquals(HoVoucher.OPEN, row(d, VOUCHER).getStatus());
		assertEquals(HoVoucher.CLOSED, row(d, "VOU-STORE-D-202612-000002").getStatus());
		assertEquals(18.0, ask(b, VOUCHER).getRest());
	}
}
