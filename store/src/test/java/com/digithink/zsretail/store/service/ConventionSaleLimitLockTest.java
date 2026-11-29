package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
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

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;

/**
 * 3.6.0, conventions limits L3: two saves of one card at the same moment, in two sessions over one in-memory H2
 * database (Hibernate, no Spring context, the real ConventionCardRepository.lockById, ConventionUsage and
 * ConventionSaleLimit), 100.000 a month and 60.000 counted by each: the first takes the card's row lock, counts, writes
 * and commits after a pause; the second waits on the lock, counts the first one's ticket, and is refused. Only one passes.
 */
class ConventionSaleLimitLockTest {

	private static SessionFactory sessions;
	private static final AtomicLong NEXT = new AtomicLong(1);
	private static long cardId;
	private static long tillId;
	private static long itemId;

	@BeforeAll
	static void database() {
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
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url",
						"jdbc:h2:mem:conventionsalelimit;DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=20000")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		try (Session s = sessions.openSession()) {
			s.beginTransaction();
			Convention ms = new Convention();
			ms.setCode("MIN-SANTE");
			ms.setName("Personnel de santé");
			ms.setOrganisation("Ministère de la Santé");
			ms.setStartDate(LocalDate.of(2026, 11, 1));
			ms.setMaxAmountPerMonth(100.0);
			s.persist(ms);
			ConventionCard card = new ConventionCard();
			card.setConvention(ms);
			card.setCardNumber("MIN-SANTE-00001");
			card.setStatus(ConventionCardStatus.ACTIVE);
			s.persist(card);
			UserAccount cashier = new UserAccount();
			cashier.setUsername("cashier");
			cashier.setPassword("x");
			s.persist(cashier);
			CashierSession till = new CashierSession();
			till.setSessionNumber("S-1");
			till.setCashier(cashier);
			till.setOpenedAt(LocalDateTime.of(2026, 11, 29, 8, 0));
			till.setOpeningCash(0.0);
			s.persist(till);
			Item item = new Item();
			item.setItemCode("PEINT");
			item.setName("Peinture");
			s.persist(item);
			s.getTransaction().commit();
			cardId = card.getId();
			tillId = till.getId();
			itemId = item.getId();
		}
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	/**
	 * One save in its own session and transaction: the recount (ConventionSaleLimit.check, 60.000 counted), then, as the
	 * save writes after it, the ticket (a use, its line of 60.000); {@code locked} counted down once the check returned,
	 * {@code pauseMs} before the commit.
	 */
	private static String save(CountDownLatch locked, long pauseMs) {
		try (Session s = sessions.openSession()) {
			JpaRepositoryFactory repositories = new JpaRepositoryFactory(s);
			ConventionUsage usage = new ConventionUsage(repositories.getRepository(SalesHeaderRepository.class),
					repositories.getRepository(SalesLineRepository.class),
					repositories.getRepository(ReturnHeaderRepository.class),
					repositories.getRepository(ReturnLineRepository.class));
			ConventionSaleLimit limit = new ConventionSaleLimit(repositories.getRepository(ConventionCardRepository.class),
					usage, () -> LocalDateTime.of(2026, 11, 29, 15, 0));
			ConventionSaleCheck.Result card = new ConventionSaleCheck.Result(1L, cardId,
					new ConventionResolver.Limits(null, null, 100.0), Collections.emptySet(), false);
			s.beginTransaction();
			try {
				limit.check(card, Collections.singletonList(new ConventionSaleLimit.Line(60.0, true, 60.0)), 1.0, () -> true,
						100.0);
				if (locked != null) {
					locked.countDown();
				}
				SalesHeader t = new SalesHeader();
				t.setSalesNumber("T-" + NEXT.getAndIncrement());
				t.setStatus(TransactionStatus.COMPLETED);
				t.setCompletedDate(LocalDateTime.of(2026, 11, 29, 15, 0));
				t.setConventionCardId(cardId);
				t.setConventionUse(true);
				t.setCashierSession(s.get(CashierSession.class, tillId));
				s.persist(t);
				SalesLine l = new SalesLine();
				l.setSalesHeader(t);
				l.setItem(s.get(Item.class, itemId));
				l.setQuantity(BigDecimal.ONE);
				l.setUnitPrice(60.0);
				l.setUnitPriceIncludingVat(60.0);
				l.setLineTotal(60.0);
				l.setLineTotalIncludingVat(60.0);
				l.setConventionAmount(60.0);
				s.persist(l);
				s.flush();
				Thread.sleep(pauseMs);
				s.getTransaction().commit();
				return "SAVED";
			} catch (ConventionSaleRefusal refusal) {
				s.getTransaction().rollback();
				return refusal.getCode();
			} catch (InterruptedException e) {
				s.getTransaction().rollback();
				throw new IllegalStateException(e);
			}
		}
	}

	@Test
	@DisplayName("Two saves of one card at once, 60.000 each and 100.000 a month: the second waits on the card's lock, counts"
			+ " the first, and is refused (CONVENTION_SALE_LIMIT_AMOUNT); exactly one passes")
	void twoSavesAtOnce() throws Exception {
		CountDownLatch firstLocked = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<String> first = pool.submit(() -> save(firstLocked, 800));
			assertTrue(firstLocked.await(20, TimeUnit.SECONDS), "the first save holds the lock");
			long started = System.nanoTime();
			Future<String> second = pool.submit(() -> save(null, 0));
			List<String> outcomes = new ArrayList<>();
			outcomes.add(first.get(30, TimeUnit.SECONDS));
			outcomes.add(second.get(30, TimeUnit.SECONDS));
			long waitedMs = (System.nanoTime() - started) / 1_000_000;
			assertEquals("[SAVED, " + ConventionSaleLimit.AMOUNT + "]", outcomes.toString());
			assertTrue(waitedMs >= 500, "the second waited for the first's commit (" + waitedMs + " ms)");
		} finally {
			pool.shutdownNow();
		}
	}
}
