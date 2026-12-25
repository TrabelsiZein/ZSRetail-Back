package com.digithink.zsretail.store.seller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.core.seller.SellerRefusal;
import com.digithink.zsretail.store.seller.repository.SellerRepository;
import com.digithink.zsretail.store.seller.service.SellerCards;
import com.digithink.zsretail.store.seller.service.SellerEvents;
import com.digithink.zsretail.store.seller.service.SellerService;

/**
 * 3.7.0, sellers B3 (docs/modules/sellers.md): the real SellerService and SellerCards over the real repositories (their
 * JPQL as it is), Hibernate over an in-memory H2 database (no Spring context), the event log in memory. The code rules,
 * the card numbers (VND-000001..., skipping a number the till reads as something else), decision 7 (a used seller is
 * deactivated, never deleted, and keeps its code), the till's list, the events.
 */
class SellerServiceTest {

	private static SessionFactory sessions;

	private Session session;
	private SellerRepository sellers;
	private SellerService service;
	private final InMemoryEventLog log = new InMemoryEventLog();

	private static synchronized SessionFactory sessions() {
		if (sessions == null) {
			Configuration configuration = new Configuration();
			ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
			scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
			for (String base : new String[] { "com.digithink.zsretail.core.model",
					"com.digithink.zsretail.core.convention.model", "com.digithink.zsretail.store.seller.model",
					"com.digithink.zsretail.store.model" }) {
				for (BeanDefinition entity : scan.findCandidateComponents(base)) {
					try {
						configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
					} catch (ClassNotFoundException e) {
						throw new IllegalStateException(e);
					}
				}
			}
			configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
			configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
			sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
					.setProperty("hibernate.connection.url", "jdbc:h2:mem:sellerservice;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
					.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
					.setProperty("hibernate.hbm2ddl.auto", "create").buildSessionFactory();
		}
		return sessions;
	}

	@BeforeEach
	void bed() throws Exception {
		session = sessions().openSession();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		sellers = repositories.getRepository(SellerRepository.class);
		SalesLineRepository lines = repositories.getRepository(SalesLineRepository.class);
		SellerCards cards = new SellerCards();
		inject(cards, "em", session);
		inject(cards, "counters", repositories.getRepository(com.digithink.zsretail.store.repository.NumberCounterRepository.class));
		service = new SellerService();
		inject(service, "sellers", sellers);
		inject(service, "lines", lines);
		inject(service, "cards", cards);
		inject(service, "events", new SellerEvents(log.eventLog()));
		tx(() -> {
			session.createNativeQuery("SET REFERENTIAL_INTEGRITY FALSE").executeUpdate();
			for (String table : new String[] { "sales_line", "seller", "number_counter", "item_barcode", "item", "loyalty_member" }) {
				session.createNativeQuery("delete from " + table).executeUpdate();
			}
			return null;
		});
	}

	@AfterEach
	void close() {
		session.close();
	}

	private static void inject(Object target, String name, Object value) throws Exception {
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
		} catch (RuntimeException e) {
			session.getTransaction().rollback();
			throw e;
		} finally {
			session.clear();
		}
	}

	private static SellerService.Form form(String code, String name) {
		SellerService.Form f = new SellerService.Form();
		f.code = code;
		f.name = name;
		return f;
	}

	private Map<String, Object> create(String code, String name) {
		return tx(() -> service.create(form(code, name), "admin"));
	}

	private static long id(Map<String, Object> seller) {
		return (Long) seller.get("id");
	}

	private SellerRefusal refused(String code, int status, Executable call) {
		SellerRefusal e = assertThrows(SellerRefusal.class, call);
		assertEquals(code, e.getCode(), e.getMessage());
		assertEquals(status, e.getStatus());
		return e;
	}

	/** A ticket line naming the seller (referential integrity off: no ticket, no item needed). */
	private void lineOf(long sellerId) {
		tx(() -> session.createNativeQuery("insert into sales_line (sales_header_id, item_id, quantity, unit_price,"
				+ " line_total, unit_price_including_vat, line_total_including_vat, synched, seller_id)"
				+ " values (1, 1, 1, 10, 10, 11.9, 11.9, false, " + sellerId + ")").executeUpdate());
	}

	@Test
	@DisplayName("A new seller: the code trimmed and upper-cased, the card VND-000001 then VND-000002, active, unused, an event")
	void create() {
		Map<String, Object> sami = create(" s01 ", "  Sami Ben Ali ");
		assertEquals("S01", sami.get("code"));
		assertEquals("Sami Ben Ali", sami.get("name"));
		assertEquals("VND-000001", sami.get("cardNumber"));
		assertEquals(true, sami.get("active"));
		assertEquals(false, sami.get("used"));
		assertEquals("VND-000002", create("S02", "Amel").get("cardNumber"));
		EventLogEntry created = log.all("SELLER_CREATED").get(0);
		assertEquals("SELLER", created.getSubjectType());
		assertEquals("S01", created.getSubjectLabel());
		assertTrue(created.getDetails().contains("Carte VND-000001"), created.getDetails());
	}

	@Test
	@DisplayName("The card skips a number the till reads already: an item's code or barcode, a loyalty card")
	void cardSkipsTakenNumbers() {
		create("S01", "Sami");
		tx(() -> {
			Item item = new Item();
			item.setItemCode("VND-000002");
			item.setName("Article mal nommé");
			item.setBarcode("vnd-000003");
			session.persist(item);
			LoyaltyMember member = new LoyaltyMember();
			member.setCardNumber("VND-000004");
			member.setFirstName("Amel");
			member.setLastName("Ben Salah");
			session.persist(member);
			return null;
		});
		assertEquals("VND-000005", create("S02", "Amel").get("cardNumber"));
		long nour = id(create("S03", "Nour"));
		Map<String, Object> replaced = tx(() -> service.newCard(nour, "admin"));
		assertEquals("VND-000007", replaced.get("cardNumber"), "VND-000006 was Nour's first card");
		assertEquals("VND-000006", log.only("SELLER_CARD_REPLACED").getOldValue());
		assertEquals("VND-000007", log.only("SELLER_CARD_REPLACED").getNewValue());
	}

	@Test
	@DisplayName("A database of before, its highest card VND-000007 and no number remembered: the next one is VND-000008")
	void existingDatabase() {
		for (String card : new String[] { "VND-000002", "VND-000007" }) {
			existing(card);
		}
		assertEquals("VND-000008", create("S01", "Sami").get("cardNumber"));
		assertEquals("VND-000009", create("S02", "Amel").get("cardNumber"));
	}

	@Test
	@DisplayName("A number is given once: not after a new card, not after the seller is deleted, made before the numbers were remembered too")
	void numberGivenOnce() {
		long old = existing("VND-000007");
		tx(() -> {
			service.delete(old);
			return null;
		});
		long sami = id(create("S01", "Sami"));
		assertEquals("VND-000008", tx(() -> service.get(sami)).get("cardNumber"));
		assertEquals("VND-000009", tx(() -> service.newCard(sami, "admin")).get("cardNumber"));
		tx(() -> {
			service.delete(sami);
			return null;
		});
		assertEquals("VND-000010", create("S02", "Amel").get("cardNumber"));
		refused(SellerRefusal.CODE_TAKEN, 409, () -> create("S02", "Autre"));
		assertThrows(IllegalStateException.class, () -> tx(() -> {
			service.create(form("S03", "Nour"), "admin");
			throw new IllegalStateException("not saved");
		}));
		assertEquals("VND-000011", create("S03", "Nour").get("cardNumber"), "a seller not saved had no card");
	}

	@Test
	@DisplayName("VND-900000 given: refused, though lower numbers look free, also once its seller is deleted; nothing written")
	void noNumberLeft() {
		long last = existing("VND-900000");
		SellerRefusal refusal = refused(SellerRefusal.NO_CARD_LEFT, 409, () -> create("S01", "Sami"));
		assertEquals("VND-900000", refusal.getParams().get("last"));
		refused(SellerRefusal.NO_CARD_LEFT, 409, () -> tx(() -> service.newCard(last, "admin")));
		assertEquals("VND-900000", tx(() -> service.get(last)).get("cardNumber"));
		tx(() -> {
			service.delete(last);
			return null;
		});
		refused(SellerRefusal.NO_CARD_LEFT, 409, () -> create("S01", "Sami"));
		assertEquals(0, tx(() -> sellers.findAll()).size());
	}

	/** A seller written before the numbers were remembered; his id. */
	private long existing(String card) {
		return tx(() -> {
			com.digithink.zsretail.store.seller.model.Seller seller = new com.digithink.zsretail.store.seller.model.Seller();
			seller.setCode("OLD" + card.substring(4));
			seller.setName("Ancien");
			seller.setCardNumber(card);
			seller.setActive(true);
			return sellers.save(seller).getId();
		});
	}

	@Test
	@DisplayName("The code: required, A-Z 0-9 '-', at most 20, unique (409 with the other seller's name); the name required")
	void codeRules() {
		refused(SellerRefusal.CODE_REQUIRED, 400, () -> create("  ", "Sami"));
		refused(SellerRefusal.CODE_INVALID, 400, () -> create("S 01", "Sami"));
		refused(SellerRefusal.CODE_TOO_LONG, 400, () -> create("S012345678901234567890", "Sami"));
		refused(SellerRefusal.NAME_REQUIRED, 400, () -> create("S01", " "));
		create("S01", "Sami");
		SellerRefusal taken = refused(SellerRefusal.CODE_TAKEN, 409, () -> create("s01", "Autre"));
		assertEquals("Sami", taken.getParams().get("name"));
		assertEquals(1, tx(() -> sellers.findAll()).size(), "nothing written");
	}

	@Test
	@DisplayName("Decision 7: a seller a ticket line names keeps its code, is never deleted, is deactivated (out of the till's"
			+ " list) and reactivated; its name may change")
	void usedSeller() {
		long sami = id(create("S01", "Sami"));
		long amel = id(create("S02", "Amel"));
		lineOf(sami);
		Map<Long, Object> used = tx(() -> service.list()).stream()
				.collect(Collectors.toMap(m -> (Long) m.get("id"), m -> m.get("used")));
		assertEquals(true, used.get(sami));
		assertEquals(false, used.get(amel));

		refused(SellerRefusal.CODE_FIXED, 409, () -> tx(() -> service.update(sami, form("S09", "Sami"), "admin")));
		assertEquals("Sami B.", tx(() -> service.update(sami, form("S01", "Sami B."), "admin")).get("name"));
		assertTrue(log.only("SELLER_UPDATED").getDetails().contains("Nom : Sami → Sami B."));
		refused(SellerRefusal.USED, 409, () -> tx(() -> {
			service.delete(sami);
			return null;
		}));

		tx(() -> service.setActive(sami, false, "admin"));
		List<Object> till = tx(() -> service.till()).stream().map(m -> m.get("code")).collect(Collectors.toList());
		assertEquals(java.util.Collections.singletonList("S02"), till, "only the active sellers");
		assertEquals(false, tx(() -> service.get(sami)).get("active"));
		tx(() -> service.setActive(sami, false, "admin"));
		assertEquals(1, log.all("SELLER_DEACTIVATED").size(), "no second event when nothing changed");
		tx(() -> service.setActive(sami, true, "admin"));
		assertEquals(1, log.all("SELLER_REACTIVATED").size());
		assertEquals(2, tx(() -> service.till()).size());
	}

	@Test
	@DisplayName("A seller no line names: its code may change (unique), it is deleted, an event with its values")
	void unusedSeller() {
		long sami = id(create("S01", "Sami"));
		create("S02", "Amel");
		refused(SellerRefusal.CODE_TAKEN, 409, () -> tx(() -> service.update(sami, form("S02", "Sami"), "admin")));
		assertEquals("S05", tx(() -> service.update(sami, form("s05", "Sami"), "admin")).get("code"));
		tx(() -> {
			service.delete(sami);
			return null;
		});
		assertFalse(tx(() -> sellers.findById(sami)).isPresent());
		assertTrue(log.only("SELLER_DELETED").getDetails().contains("Code S05"));
		refused(SellerRefusal.NOT_FOUND, 404, () -> tx(() -> service.get(sami)));
	}
}
