package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

import com.digithink.zsretail.core.dto.report.SalesReportRowDTO;
import com.digithink.zsretail.core.dto.report.SessionReportRowDTO;
import com.digithink.zsretail.store.controller.SalesReportAPI;
import com.digithink.zsretail.store.dto.SessionReportDTO;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;

/**
 * 3.9.0, "passation de caisse" steps 1 and 2: the sales report and the sessions report per cashier group by the
 * ticket's own user, on H2 made by Hibernate. Day 1, one cashier per session: the rows the report gave before (the session's cashier). Day 2, one
 * session of amira with tickets of amira and bilel: each has their own; a ticket without a user stays with the
 * session's cashier; a ticket with neither is left out, as before.
 */
class SalesReportCashierTest {

	private static final LocalDate DAY_1 = LocalDate.of(2026, 12, 1);
	private static final LocalDate DAY_2 = DAY_1.plusDays(1);

	private static SessionFactory sessions;
	private static Session session;
	private static SalesReportService report;
	private static Item item;
	private static int numbers;

	@BeforeAll
	static void database() throws Exception {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
			configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
		}
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:salesreportcashier;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		session = sessions.openSession();
		session.beginTransaction();

		item = new Item();
		item.setItemCode("A");
		item.setName("Alpha");
		item.setType(ItemType.PRODUCT);
		session.persist(item);
		UserAccount amira = user("amira");
		UserAccount bilel = user("bilel");

		CashierSession ofAmira = till("S1", amira, DAY_1);
		CashierSession ofBilel = till("S2", bilel, DAY_1);
		ticket(DAY_1, ofAmira, amira, TransactionStatus.COMPLETED, 10.0, 20.0);
		ticket(DAY_1, ofAmira, amira, TransactionStatus.COMPLETED, 30.0);
		ticket(DAY_1, ofBilel, bilel, TransactionStatus.COMPLETED, 5.0);

		CashierSession shared = till("S3", amira, DAY_2);
		ticket(DAY_2, shared, amira, TransactionStatus.COMPLETED, 10.0);
		ticket(DAY_2, shared, bilel, TransactionStatus.COMPLETED, 20.0, 20.0);
		ticket(DAY_2, shared, null, TransactionStatus.COMPLETED, 7.0);
		ticket(DAY_2, null, null, TransactionStatus.COMPLETED, 99.0);
		ticket(DAY_2, shared, bilel, TransactionStatus.CANCELLED, 99.0);
		session.getTransaction().commit();

		report = new SalesReportService();
		Field em = SalesReportService.class.getDeclaredField("em");
		em.setAccessible(true);
		em.set(report, session);
	}

	@AfterAll
	static void close() {
		session.close();
		sessions.close();
	}

	private static UserAccount user(String username) {
		UserAccount user = new UserAccount();
		user.setUsername(username);
		user.setPassword("-");
		user.setFullName(username);
		session.persist(user);
		return user;
	}

	private static CashierSession till(String number, UserAccount cashier, LocalDate day) {
		CashierSession till = new CashierSession();
		till.setSessionNumber(number);
		till.setCashier(cashier);
		till.setOpenedAt(day.atTime(8, 0));
		till.setOpeningCash(0.0);
		session.persist(till);
		return till;
	}

	/** A ticket, one line per amount. */
	private static void ticket(LocalDate day, CashierSession till, UserAccount user, TransactionStatus status,
			double... amounts) {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber("T" + (++numbers));
		ticket.setSalesDate(day.atTime(10, 0));
		ticket.setStatus(status);
		ticket.setCashierSession(till);
		ticket.setCreatedByUser(user);
		double total = 0;
		for (double amount : amounts) {
			total += amount;
		}
		ticket.setTotalAmount(total);
		session.persist(ticket);
		for (double amount : amounts) {
			SalesLine line = new SalesLine();
			line.setSalesHeader(ticket);
			line.setItem(item);
			line.setQuantity(BigDecimal.ONE);
			line.setUnitPrice(amount);
			line.setUnitPriceIncludingVat(amount);
			line.setLineTotal(amount);
			line.setLineTotalIncludingVat(amount);
			session.persist(line);
		}
	}

	/** The day's rows in the report's order: cashier -> "tickets / total with VAT". */
	private static Map<String, String> rows(LocalDate day) {
		List<SalesReportRowDTO> rows = report.getSalesReport(day, day, "CASHIER");
		Map<String, String> result = new LinkedHashMap<>();
		for (SalesReportRowDTO row : rows) {
			result.put(row.getGroupLabel(), row.getNbTransactions() + " / " + row.getTotalTtc());
		}
		return result;
	}

	@Test
	@DisplayName("One cashier per session: each cashier's tickets and total, as by the session's cashier")
	void oneCashierPerSession() {
		assertEquals("{amira=2 / 60.0, bilel=1 / 5.0}", rows(DAY_1).toString());
	}

	@Test
	@DisplayName("Several cashiers in one session: each ticket under its own user; without a user the session's cashier;"
			+ " with neither, left out")
	void severalCashiersInOneSession() {
		assertEquals("{bilel=1 / 40.0, amira=2 / 17.0}", rows(DAY_2).toString());
	}

	/** The sessions report's rows: cashier -> "sessions / tickets / amount". */
	private static Map<String, String> sessionRows(LocalDate day) {
		Map<String, String> result = new LinkedHashMap<>();
		for (SessionReportRowDTO row : report.getSessionReport(day, day, "CASHIER")) {
			result.put(row.getGroupLabel(), row.getNbSessions() + " / " + row.getNbTransactions() + " / " + row.getTotalAmount());
		}
		return result;
	}

	@Test
	@DisplayName("Sessions report, one cashier per session: as by the session's cashier")
	void sessionsReportOneCashier() {
		assertEquals("{amira=1 / 2 / 60.0, bilel=1 / 1 / 5.0}", sessionRows(DAY_1).toString());
	}

	@Test
	@DisplayName("Sessions report, several cashiers in one session: tickets and amounts under their own user, the session"
			+ " counted for each; with neither user nor session, (no cashier) as before")
	void sessionsReportSeveralCashiers() {
		assertEquals("{(no cashier)=0 / 1 / 99.0, bilel=1 / 1 / 40.0, amira=1 / 2 / 17.0}", sessionRows(DAY_2).toString());
	}

	@Test
	@DisplayName("Sessions report, the total line (step 4b): the session of two cashiers counts once, whatever the grouping;"
			+ " one cashier per session: the sum of the rows, as before")
	void sessionsReportTotal() {
		assertEquals(1, report.countSessions(DAY_2, DAY_2));
		assertEquals(2, report.countSessions(DAY_1, DAY_1));
		for (String groupBy : new String[] { "CASHIER", "DAY", "PAYMENT_METHOD" }) {
			SessionReportDTO answer = (SessionReportDTO) new SalesReportAPI(report).getSessionReport(DAY_2, DAY_2, groupBy)
					.getBody();
			assertEquals(1, answer.getTotalSessions(), groupBy);
			assertEquals(report.getSessionReport(DAY_2, DAY_2, groupBy), answer.getRows(), groupBy);
		}
	}
}
