package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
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

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.dto.ConventionStatementRowDTO;
import com.digithink.zsretail.core.convention.dto.ConventionStatementTicketDTO;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.service.ConventionStatementExcel;
import com.digithink.zsretail.core.convention.service.ConventionStatementPeriod;
import com.digithink.zsretail.core.convention.service.ConventionStatementQuery;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.utils.ExportLabels;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.store.holink.enumeration.SalesCopyType;
import com.digithink.zsretail.store.holink.repository.JpaSalesDocumentSource;

/**
 * 3.6.0, conventions step 5, part B1: the store's Relevé over the real repositories and their JPQL (Hibernate over an
 * in-memory H2 database, as ConventionReturnTest): the tickets taken (the convention's, sold, with a benefit, in the
 * period), one row per card with its net figures and uses, the totals, the search, the page; the tickets of one card,
 * their returns (one made the next month, given back to the month of the sale), the cashier.
 */
class ConventionStatementTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 3);
	private static SessionFactory sessions;
	private static final AtomicLong NEXT = new AtomicLong(1);

	private Session session;
	private ConventionStatement statement;
	private CashierSession till;
	private UserAccount cashier;
	private Item item;
	private Item stampItem;
	private Convention health;
	private Convention other;
	private ConventionCard amal;
	private ConventionCard second;
	private ConventionCard otherCard;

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
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:conventionstatement;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	@BeforeEach
	void open() {
		session = sessions.openSession();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		statement = new ConventionStatement(repositories.getRepository(SalesHeaderRepository.class),
				repositories.getRepository(SalesLineRepository.class),
				repositories.getRepository(ReturnLineRepository.class),
				repositories.getRepository(ConventionCardRepository.class));
		tx(() -> {
			for (String entity : new String[] { "ReturnLine", "ReturnHeader", "SalesLine", "SalesHeader", "CashierSession",
					"UserAccount", "Item", "ConventionCard", "Convention" }) {
				session.createQuery("delete from " + entity).executeUpdate();
			}
			cashier = new UserAccount();
			cashier.setUsername("sami");
			cashier.setFullName("Sami Caissier");
			cashier.setPassword("x");
			session.persist(cashier);
			till = new CashierSession();
			till.setSessionNumber("S-1");
			till.setCashier(cashier);
			till.setOpenedAt(LocalDateTime.of(2026, 11, 1, 8, 0));
			till.setOpeningCash(0.0);
			session.persist(till);
			item = item("PEINT");
			stampItem = item(ReturnHeaderService.TAX_STAMP_CODE);
			health = convention("SANTE");
			other = convention("AUTRE");
			amal = card(health, "SANTE-00001", "Amal Ben Salah");
			second = card(health, "SANTE-00002", null);
			otherCard = card(other, "AUTRE-00001", "Autre");
			return null;
		});
	}

	@AfterEach
	void closeSession() {
		session.close();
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

	private Item item(String code) {
		Item i = new Item();
		i.setItemCode(code);
		i.setName(code);
		session.persist(i);
		return i;
	}

	private Convention convention(String code) {
		Convention c = new Convention();
		c.setCode(code);
		c.setName("Convention " + code);
		c.setOrganisation("Ministère");
		c.setStartDate(LocalDate.of(2026, 1, 1));
		session.persist(c);
		return c;
	}

	private ConventionCard card(Convention convention, String number, String holder) {
		ConventionCard c = new ConventionCard();
		c.setCardNumber(number);
		c.setConvention(convention);
		c.setHolderName(holder);
		session.persist(c);
		return c;
	}

	/** A line: quantity, unit price TTC, line TTC, convention amount (null: not counted). */
	private static Object[] line(String quantity, double unitTtc, double ttc, Double amount) {
		return new Object[] { quantity, unitTtc, ttc, amount };
	}

	/** A ticket as the completing saves write it (the stamp line added when stamp is true). */
	private SalesHeader sold(Convention convention, ConventionCard card, LocalDateTime completed, TransactionStatus status,
			Boolean use, Double loyalty, boolean stamp, Object[]... lines) {
		return tx(() -> {
			SalesHeader t = new SalesHeader();
			t.setSalesNumber("T-" + NEXT.getAndIncrement());
			t.setSalesDate(completed.minusMinutes(5));
			t.setCompletedDate(completed);
			t.setStatus(status);
			t.setConventionId(convention.getId());
			t.setConventionCardId(card.getId());
			t.setConventionUse(use);
			t.setLoyaltyDeductionAmount(loyalty);
			t.setDiscountAmount(0.0);
			t.setCashierSession(session.get(CashierSession.class, till.getId()));
			t.setCreatedByUser(session.get(UserAccount.class, cashier.getId()));
			session.persist(t);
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
		l.setItem(session.get(Item.class, of.getId()));
		l.setQuantity(new BigDecimal(quantity));
		l.setUnitPrice(unitTtc);
		l.setUnitPriceIncludingVat(unitTtc);
		l.setLineTotal(ttc);
		l.setLineTotalIncludingVat(ttc);
		l.setConventionAmount(amount);
		session.persist(l);
	}

	/** A return of {quantity} of the ticket's first line, on that date. */
	private String returned(SalesHeader ticket, LocalDateTime date, String quantity) {
		return tx(() -> {
			SalesHeader sale = session.get(SalesHeader.class, ticket.getId());
			List<SalesLine> all = session.createQuery("from SalesLine l where l.salesHeader = :t order by l.id",
					SalesLine.class).setParameter("t", sale).getResultList();
			ReturnHeader r = new ReturnHeader();
			r.setReturnNumber("R-" + NEXT.getAndIncrement());
			r.setReturnDate(date);
			r.setOriginalSalesHeader(sale);
			r.setStatus(TransactionStatus.COMPLETED);
			session.persist(r);
			ReturnLine rl = new ReturnLine();
			rl.setReturnHeader(r);
			rl.setOriginalSalesLine(all.get(0));
			rl.setItem(session.get(Item.class, item.getId()));
			rl.setQuantity(new BigDecimal(quantity));
			rl.setUnitPrice(0.0);
			rl.setUnitPriceIncludingVat(0.0);
			rl.setLineTotal(0.0);
			rl.setLineTotalIncludingVat(0.0);
			session.persist(rl);
			return r.getReturnNumber();
		});
	}

	private static LocalDateTime nov(int day, int hour) {
		return LocalDateTime.of(2026, 11, day, hour, 0);
	}

	private static ConventionStatementPeriod november() {
		return ConventionStatementPeriod.of("2026-11-01", "2026-11-30", TODAY);
	}

	private static void money(String expected, Object actual) {
		assertEquals(new BigDecimal(expected), actual, "expected " + expected + ", got " + actual);
	}

	@SuppressWarnings("unchecked")
	private static List<ConventionStatementRowDTO> rows(Map<String, Object> answer) {
		return (List<ConventionStatementRowDTO>) answer.get("content");
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> totals(Map<String, Object> answer) {
		return (Map<String, Object>) answer.get("totals");
	}

	/** The month's data of the tests below. */
	private String november4ReturnNumber;

	private void novemberData() {
		// Card 1: a line capped at the month's amount (100 at 20 %, g = 0.5: 90 paid, 40 counted), with the stamp
		sold(health, amal, nov(10, 10), TransactionStatus.COMPLETED, true, null, true, line("1", 100.0, 90.0, 40.0));
		// Card 1: paid partly with points (a payment): paid = TTC
		sold(health, amal, nov(12, 10), TransactionStatus.REFUNDED, true, 20.0, false, line("2", 50.0, 100.0, 100.0));
		// Card 2: 1 of 3 returned on 20 November
		SalesHeader partial = sold(health, second, nov(15, 10), TransactionStatus.COMPLETED, true, null, false,
				line("3", 12.5, 30.0, 30.0));
		returned(partial, nov(20, 11), "1");
		// Card 2: sold on 30 November, returned in full on 1 December (option B gave the use back)
		SalesHeader late = sold(health, second, nov(30, 23), TransactionStatus.COMPLETED, false, null, false,
				line("1", 20.0, 16.0, 16.0));
		november4ReturnNumber = returned(late, LocalDateTime.of(2026, 12, 1, 9, 0), "1");
		// Not taken: a card without a benefit, a held ticket, a cancelled one, another convention, December
		sold(health, amal, nov(11, 10), TransactionStatus.COMPLETED, null, null, false, line("1", 10.0, 10.0, null));
		sold(health, amal, nov(13, 10), TransactionStatus.PENDING, null, null, false, line("1", 10.0, 8.0, null));
		sold(health, amal, nov(14, 10), TransactionStatus.CANCELLED, true, null, false, line("1", 10.0, 8.0, 8.0));
		sold(other, otherCard, nov(14, 11), TransactionStatus.COMPLETED, true, null, false, line("1", 10.0, 8.0, 8.0));
		sold(health, amal, LocalDateTime.of(2026, 12, 2, 10, 0), TransactionStatus.COMPLETED, true, null, false,
				line("1", 10.0, 8.0, 8.0));
	}

	@Test
	@DisplayName("One row per card, net of the returns (one made the next month goes back to November), its uses; the"
			+ " totals; nothing of a card without benefit, a held or cancelled ticket, another convention, another month")
	void byCard() {
		novemberData();
		Map<String, Object> answer = tx(() -> statement.statement(health, november(), null, 0, 20));
		List<ConventionStatementRowDTO> rows = rows(answer);
		assertEquals(2, rows.size());
		ConventionStatementRowDTO first = rows.get(0);
		assertEquals("SANTE-00001", first.getCardNumber());
		assertEquals("Amal Ben Salah", first.getHolderName());
		assertEquals(2, first.getTickets());
		money("200.000", first.getPublicAmount());
		money("190.000", first.getPaidAmount());
		money("10.000", first.getDiscountAmount());
		ConventionStatementRowDTO two = rows.get(1);
		assertEquals("SANTE-00002", two.getCardNumber());
		assertEquals(null, two.getHolderName());
		assertEquals(1, two.getTickets(), "the ticket returned in full gave its use back");
		money("25.000", two.getPublicAmount());
		money("20.000", two.getPaidAmount());
		money("5.000", two.getDiscountAmount());
		Map<String, Object> totals = totals(answer);
		assertEquals(2, totals.get("cards"));
		assertEquals(3L, totals.get("tickets"));
		money("225.000", totals.get("publicAmount"));
		money("210.000", totals.get("paidAmount"));
		money("15.000", totals.get("discountAmount"));
		assertEquals("2026-11-01", answer.get("from"));
		assertEquals("2026-11-30", answer.get("to"));
		// December: the 2 December ticket only; the 1 December return belongs to November
		Map<String, Object> december = tx(() -> statement.statement(health,
				ConventionStatementPeriod.of(null, null, TODAY), null, 0, 20));
		assertEquals(1, rows(december).size());
		money("8.000", rows(december).get(0).getPaidAmount());
	}

	@Test
	@DisplayName("The search (the card number or the holder's name, case ignored) and the page; the totals follow the search")
	void searchAndPage() {
		novemberData();
		Map<String, Object> byHolder = tx(() -> statement.statement(health, november(), " amal ", 0, 20));
		assertEquals(1, rows(byHolder).size());
		assertEquals("SANTE-00001", rows(byHolder).get(0).getCardNumber());
		assertEquals(1, totals(byHolder).get("cards"));
		Map<String, Object> byNumber = tx(() -> statement.statement(health, november(), "00002", 0, 20));
		assertEquals("SANTE-00002", rows(byNumber).get(0).getCardNumber());
		Map<String, Object> page = tx(() -> statement.statement(health, november(), null, 1, 1));
		assertEquals(1, rows(page).size());
		assertEquals("SANTE-00002", rows(page).get(0).getCardNumber());
		assertEquals(2, page.get("totalElements"));
		assertEquals(2, page.get("totalPages"));
		assertEquals(2, totals(page).get("cards"), "the totals of every row, not of the page");
		Map<String, Object> none = tx(() -> statement.statement(other,
				ConventionStatementPeriod.of("2026-10-01", "2026-10-31", TODAY), null, 0, 20));
		assertTrue(rows(none).isEmpty());
		assertEquals(0, totals(none).get("cards"));
	}

	@Test
	@DisplayName("B3: a store refuses the head office's forms (the view by store, a store filter) with a code; the view"
			+ " by card asked as such is B1's answer")
	void headOfficeFormsRefused() {
		novemberData();
		for (ConventionStatementQuery query : Arrays.asList(ConventionStatementQuery.of("store", null, null, 0, 20),
				ConventionStatementQuery.of("card", 7L, null, 0, 20))) {
			ConventionException refused = assertThrows(ConventionException.class,
					() -> tx(() -> statement.statement(health, november(), query)));
			assertEquals(ConventionStatementQuery.HEAD_OFFICE_ONLY, refused.getCode());
		}
		assertThrows(ConventionException.class, () -> tx(() -> statement.tickets(health, amal, 7L, november(), 0, 50)));
		assertEquals(rows(tx(() -> statement.statement(health, november(), null, 0, 20))), rows(tx(
				() -> statement.statement(health, november(), ConventionStatementQuery.of("CARD", null, null, 0, 20)))));
	}

	@Test
	@DisplayName("B4, the store's file: sheet 1's total = the page's to the millime; the tickets of its cards by card"
			+ " then date, the late return attached, \"rendu\", the tickets total = sheet 1's; the search; no store column;"
			+ " the head office's forms refused")
	void excelFile() throws Exception {
		novemberData();
		Map<String, Object> page = totals(tx(() -> statement.statement(health, november(), null, 0, 20)));
		org.apache.poi.xssf.usermodel.XSSFWorkbook file = file(null);
		org.apache.poi.ss.usermodel.Sheet rows = file.getSheetAt(0);
		org.apache.poi.ss.usermodel.Row total = startingWith(rows, "Total");
		assertEquals(3L, (long) total.getCell(2).getNumericCellValue());
		money(page.get("publicAmount").toString(), BigDecimal.valueOf(total.getCell(3).getNumericCellValue()).setScale(3, java.math.RoundingMode.HALF_UP));
		money(page.get("discountAmount").toString(), BigDecimal.valueOf(total.getCell(4).getNumericCellValue()).setScale(3, java.math.RoundingMode.HALF_UP));
		money(page.get("paidAmount").toString(), BigDecimal.valueOf(total.getCell(5).getNumericCellValue()).setScale(3, java.math.RoundingMode.HALF_UP));
		assertEquals(null, total.getCell(6), "no head office column at a store");
		org.apache.poi.ss.usermodel.Sheet tickets = file.getSheet("Tickets");
		org.apache.poi.ss.usermodel.Row header = startingWith(tickets, "Carte");
		assertEquals("Date", header.getCell(2).getStringCellValue(), "no store column at a store");
		List<String> order = new ArrayList<>();
		for (int r = header.getRowNum() + 1; tickets.getRow(r) != null; r++) {
			order.add(tickets.getRow(r).getCell(0).getStringCellValue());
		}
		assertEquals(Arrays.asList("SANTE-00001", "SANTE-00001", "SANTE-00002", "SANTE-00002"), order);
		org.apache.poi.ss.usermodel.Row late = tickets.getRow(header.getRowNum() + 4);
		assertEquals(november4ReturnNumber, late.getCell(9).getStringCellValue());
		assertEquals("Oui", late.getCell(12).getStringCellValue());
		org.apache.poi.ss.usermodel.Row ticketsTotal = startingWith(tickets, "Total");
		assertEquals(3L, (long) ticketsTotal.getCell(5).getNumericCellValue());
		money(page.get("publicAmount").toString(), BigDecimal.valueOf(ticketsTotal.getCell(13).getNumericCellValue()).setScale(3, java.math.RoundingMode.HALF_UP));
		money(page.get("paidAmount").toString(), BigDecimal.valueOf(ticketsTotal.getCell(15).getNumericCellValue()).setScale(3, java.math.RoundingMode.HALF_UP));
		file.close();
		org.apache.poi.xssf.usermodel.XSSFWorkbook search = file("amal");
		assertEquals("SANTE-00001", search.getSheetAt(0).getRow(startingWith(search.getSheetAt(0), "Carte").getRowNum() + 1)
				.getCell(0).getStringCellValue());
		assertEquals(null, startingWith(search.getSheet("Tickets"), "SANTE-00002"));
		search.close();
		ConventionException refused = assertThrows(ConventionException.class, () -> tx(() -> {
			statement.export(health, november(), ConventionStatementQuery.of("store", null, null, 0, 1), 20000,
					new ConventionStatementExcel(health, november(), ConventionStatementQuery.of("store", null, null, 0, 1),
							ExportLabels.Lang.FR, LocalDateTime.now()));
			return null;
		}));
		assertEquals(ConventionStatementQuery.HEAD_OFFICE_ONLY, refused.getCode());
	}

	private org.apache.poi.xssf.usermodel.XSSFWorkbook file(String search) throws Exception {
		ConventionStatementQuery query = ConventionStatementQuery.of(null, null, search, 0, 1);
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		try (ConventionStatementExcel excel = new ConventionStatementExcel(health, november(), query, ExportLabels.Lang.FR,
				LocalDateTime.of(2026, 12, 3, 9, 0))) {
			tx(() -> {
				statement.export(health, november(), query, ConventionStatementExcel.LIMIT, excel);
				return null;
			});
			excel.write(out);
		}
		return new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(out.toByteArray()));
	}

	private static org.apache.poi.ss.usermodel.Row startingWith(org.apache.poi.ss.usermodel.Sheet sheet, String text) {
		for (org.apache.poi.ss.usermodel.Row row : sheet) {
			org.apache.poi.ss.usermodel.Cell first = row.getCell(0);
			if (first != null && first.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING
					&& text.equals(first.getStringCellValue())) {
				return row;
			}
		}
		return null;
	}

	@Test
	@DisplayName("The tickets of a card: by completed date, the cashier, the use, each return (the next month's too),"
			+ " returned in full marked, the net")
	void ticketsOfACard() {
		novemberData();
		Map<String, Object> answer = tx(() -> statement.tickets(health, second, november()));
		assertEquals("SANTE-00002", answer.get("cardNumber"));
		assertFalse(answer.containsKey("holderName"));
		@SuppressWarnings("unchecked")
		List<ConventionStatementTicketDTO> tickets = (List<ConventionStatementTicketDTO>) answer.get("tickets");
		assertEquals(2, tickets.size());
		ConventionStatementTicketDTO partial = tickets.get(0);
		assertEquals("Sami Caissier", partial.getCashier());
		assertEquals(Boolean.TRUE, partial.getUse());
		assertFalse(partial.isReturnedInFull());
		money("37.500", partial.getPublicAmount());
		money("30.000", partial.getPaidAmount());
		assertEquals(1, partial.getReturns().size());
		money("10.000", partial.getReturns().get(0).getPaidAmount());
		money("20.000", partial.getNetPaidAmount());
		ConventionStatementTicketDTO late = tickets.get(1);
		assertEquals(Boolean.FALSE, late.getUse());
		assertTrue(late.isReturnedInFull(), "rendu");
		assertEquals(november4ReturnNumber, late.getReturns().get(0).getReturnNumber());
		assertEquals(LocalDateTime.of(2026, 12, 1, 9, 0), late.getReturns().get(0).getReturnDate());
		money("0.000", late.getNetPaidAmount());
		@SuppressWarnings("unchecked")
		Map<String, Object> totals = (Map<String, Object>) answer.get("totals");
		assertEquals(1L, totals.get("tickets"));
		money("20.000", totals.get("paidAmount"));
		// Card 1: its two tickets (the capped one first), the stamp out of the figures
		@SuppressWarnings("unchecked")
		List<ConventionStatementTicketDTO> first = (List<ConventionStatementTicketDTO>) tx(
				() -> statement.tickets(health, amal, november())).get("tickets");
		assertEquals(2, first.size());
		money("100.000", first.get(0).getPublicAmount());
		money("90.000", first.get(0).getPaidAmount());
		assertEquals("COMPLETED", first.get(0).getStatus());
		assertEquals("REFUNDED", first.get(1).getStatus());
		money("100.000", first.get(1).getPaidAmount());
		assertTrue(new ArrayList<>(first.get(1).getReturns()).isEmpty());
	}

	// ─── Part B2: the copies' figures, the head office's sum ─────────────

	/** The store's document source over the same repositories (what SALES_PUSH sends). */
	private JpaSalesDocumentSource copies() {
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		return new JpaSalesDocumentSource(repositories.getRepository(SalesHeaderRepository.class),
				repositories.getRepository(SalesLineRepository.class), repositories.getRepository(PaymentRepository.class),
				repositories.getRepository(ReturnHeaderRepository.class),
				repositories.getRepository(ReturnLineRepository.class), null, null, null, null,
				repositories.getRepository(ConventionCardRepository.class));
	}

	private TicketCopyDTO ticketCopy(SalesHeader ticket) {
		return tx(() -> (TicketCopyDTO) copies().loadCopy(SalesCopyType.TICKET, ticket.getId()));
	}

	private ReturnCopyDTO returnCopy(String number) {
		return tx(() -> {
			Long id = session.createQuery("select r.id from ReturnHeader r where r.returnNumber = :n", Long.class)
					.setParameter("n", number).getSingleResult();
			return (ReturnCopyDTO) copies().loadCopy(SalesCopyType.RETURN, id);
		});
	}

	/** A ticket of three, each returned alone: 3.333, 3.334, 3.333 of 10.000 (the returns' numbers). */
	private List<String> thirds(SalesHeader[] ticket) {
		ticket[0] = sold(health, amal, nov(20, 10), TransactionStatus.COMPLETED, true, null, false,
				line("3", 3.3333333, 10.0, 10.0));
		List<String> numbers = new ArrayList<>();
		for (int day = 21; day <= 23; day++) {
			numbers.add(returned(ticket[0], nov(day, 10), "1"));
		}
		return numbers;
	}

	/**
	 * The head office's sum as B3 will make it (R1's rule): each copy's figure as SQL Server casts a float to
	 * decimal(38,18), summed exactly, then 9 places, then half up to the millime.
	 */
	private static BigDecimal headOfficeSum(List<Double> figures) {
		BigDecimal sum = BigDecimal.ZERO;
		for (Double figure : figures) {
			if (figure != null) {
				sum = sum.add(new BigDecimal(figure).setScale(18, java.math.RoundingMode.HALF_UP));
			}
		}
		return sum.setScale(9, java.math.RoundingMode.HALF_UP).setScale(3, java.math.RoundingMode.HALF_UP);
	}

	@Test
	@DisplayName("B2: the store's Relevé = the sum of the copies at the head office, to the millime, for each card and in"
			+ " all: tickets of the period (with a benefit, sold) less the returns given back to them (the next month's too,"
			+ " a full return netting the ticket to exactly 0, three thirds of 10.000)")
	void relevéEqualsTheCopiesSum() {
		novemberData();
		thirds(new SalesHeader[1]);
		// Every document as SALES_PUSH sends it, of the whole database
		List<TicketCopyDTO> tickets = new ArrayList<>();
		for (Long id : tx(() -> session.createQuery("select h.id from SalesHeader h", Long.class).getResultList())) {
			tickets.add(tx(() -> (TicketCopyDTO) copies().loadCopy(SalesCopyType.TICKET, id)));
		}
		List<ReturnCopyDTO> returns = new ArrayList<>();
		for (Long id : tx(() -> session.createQuery("select r.id from ReturnHeader r", Long.class).getResultList())) {
			returns.add(tx(() -> (ReturnCopyDTO) copies().loadCopy(SalesCopyType.RETURN, id)));
		}
		Map<String, Object> answer = tx(() -> statement.statement(health, november(), null, 0, 20));
		LocalDateTime from = november().start();
		LocalDateTime to = november().end();
		for (ConventionStatementRowDTO row : rows(answer)) {
			List<Double> publicIn = new ArrayList<>();
			List<Double> paidIn = new ArrayList<>();
			for (TicketCopyDTO t : tickets) {
				if ("SANTE".equals(t.getConventionCode()) && row.getCardNumber().equals(t.getConventionCardNumber())
						&& t.getConventionUse() != null && !t.getCompletedDate().isBefore(from)
						&& t.getCompletedDate().isBefore(to)
						&& ("COMPLETED".equals(t.getStatus()) || "REFUNDED".equals(t.getStatus()))) {
					publicIn.add(t.getConventionPublicAmount());
					paidIn.add(t.getConventionPaidAmount());
				}
			}
			for (ReturnCopyDTO r : returns) {
				if ("SANTE".equals(r.getConventionCode()) && row.getCardNumber().equals(r.getConventionCardNumber())
						&& "COMPLETED".equals(r.getStatus()) && !r.getOriginalCompletedDate().isBefore(from)
						&& r.getOriginalCompletedDate().isBefore(to) && r.getConventionPublicAmount() != null) {
					publicIn.add(-r.getConventionPublicAmount());
					paidIn.add(-r.getConventionPaidAmount());
				}
			}
			assertEquals(row.getPublicAmount(), headOfficeSum(publicIn), row.getCardNumber() + " public");
			assertEquals(row.getPaidAmount(), headOfficeSum(paidIn), row.getCardNumber() + " paid");
		}
		money("225.000", totals(answer).get("publicAmount")); // B1's, the thirds' ticket netted to exactly 0
	}

	@Test
	@DisplayName("B2: a ticket's copy carries its figures as sold (sent again after a full return, the same); each return"
			+ " its own share, fixed once made: a later return never changes an earlier one's copy (same JSON, same hash)")
	void copiesFigures() throws Exception {
		SalesHeader[] ticket = new SalesHeader[1];
		ticket[0] = sold(health, amal, nov(20, 10), TransactionStatus.COMPLETED, true, null, false,
				line("3", 3.3333333, 10.0, 10.0));
		TicketCopyDTO sold = ticketCopy(ticket[0]);
		assertEquals(10.0, sold.getConventionPublicAmount());
		assertEquals(10.0, sold.getConventionPaidAmount());
		String first = returned(ticket[0], nov(21, 10), "1");
		ReturnCopyDTO firstCopy = returnCopy(first);
		assertEquals(3.333, firstCopy.getConventionPublicAmount());
		assertEquals(3.333, firstCopy.getConventionPaidAmount());
		String second = returned(ticket[0], nov(22, 10), "1");
		String third = returned(ticket[0], nov(23, 10), "1");
		assertEquals(firstCopy, returnCopy(first), "fixed once made: the same copy, so the same JSON and hash");
		assertEquals(3.334, returnCopy(second).getConventionPublicAmount());
		assertEquals(3.333, returnCopy(third).getConventionPaidAmount());
		tx(() -> {
			session.get(SalesHeader.class, ticket[0].getId()).setConventionUse(Boolean.FALSE); // option B: use given back
			return null;
		});
		TicketCopyDTO again = ticketCopy(ticket[0]);
		assertEquals(Boolean.FALSE, again.getConventionUse());
		assertEquals(10.0, again.getConventionPublicAmount(), "as sold, after the full return too");
		assertEquals(10.0, again.getConventionPaidAmount());
	}

	@Test
	@DisplayName("B2: a card ticket without a benefit, a return of it: no figure (the JSON of U1); the capped line's"
			+ " ticket: 100.000 public, 90.000 paid (the limits' 40 never used)")
	void noFigureWithoutBenefit() {
		SalesHeader none = sold(health, amal, nov(11, 10), TransactionStatus.COMPLETED, null, null, false,
				line("1", 10.0, 10.0, null));
		TicketCopyDTO copy = ticketCopy(none);
		assertEquals("SANTE-00001", copy.getConventionCardNumber());
		assertEquals(null, copy.getConventionPublicAmount());
		assertEquals(null, copy.getConventionPaidAmount());
		ReturnCopyDTO back = returnCopy(returned(none, nov(12, 10), "1"));
		assertEquals("SANTE-00001", back.getConventionCardNumber());
		assertEquals(null, back.getConventionPublicAmount());
		SalesHeader capped = sold(health, amal, nov(10, 10), TransactionStatus.COMPLETED, true, null, true,
				line("1", 100.0, 90.0, 40.0));
		TicketCopyDTO cappedCopy = ticketCopy(capped);
		assertEquals(100.0, cappedCopy.getConventionPublicAmount());
		assertEquals(90.0, cappedCopy.getConventionPaidAmount());
		assertEquals(40.0, cappedCopy.getConventionAmount(), "the limits' own figure, unchanged");
	}
}
