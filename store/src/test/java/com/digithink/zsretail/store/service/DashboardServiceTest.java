package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.dto.DashboardTodayDTO;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.13.0: the home page's amounts of the day follow "Voir montants session" (SessionAmounts.dayHidden): without the
 * right, while a session of the day is not finally closed, the sales and returns amounts are not sent; the counts
 * stay. With the right, and once every session of the day is finally closed, the answer is the one of before.
 */
class DashboardServiceTest {

	private final SalesHeaderRepository sales = mock(SalesHeaderRepository.class);
	private final ReturnHeaderRepository returns = mock(ReturnHeaderRepository.class);
	private final CashierSessionRepository sessions = mock(CashierSessionRepository.class);
	private final CurrentUserProvider user = mock(CurrentUserProvider.class);
	private final DashboardService service = new DashboardService();

	private final List<SalesHeader> todaySales = new ArrayList<>();
	private final List<ReturnHeader> todayReturns = new ArrayList<>();
	private final List<CashierSession> open = new ArrayList<>();

	@BeforeEach
	void setUp() {
		ReflectionTestUtils.setField(service, "salesHeaderRepository", sales);
		ReflectionTestUtils.setField(service, "returnHeaderRepository", returns);
		ReflectionTestUtils.setField(service, "cashierSessionRepository", sessions);
		ReflectionTestUtils.setField(service, "currentUserProvider", user);
		when(sales.findBySalesDateBetweenAndStatus(any(), any(), eq(TransactionStatus.COMPLETED))).thenReturn(todaySales);
		when(sales.findByStatus(TransactionStatus.PENDING)).thenReturn(Arrays.asList(new SalesHeader(), new SalesHeader()));
		when(returns.findByCreatedAtAfter(any())).thenReturn(todayReturns);
		when(sessions.findByStatus(SessionStatus.OPENED)).thenReturn(open);
	}

	private void right(boolean held) {
		when(user.currentUserHasPermission(SessionAmounts.PERMISSION)).thenReturn(held);
	}

	private static CashierSession session(SessionStatus status) {
		CashierSession session = new CashierSession();
		session.setStatus(status);
		return session;
	}

	private void sale(double amount, CashierSession session) {
		SalesHeader sale = new SalesHeader();
		sale.setTotalAmount(amount);
		sale.setCashierSession(session);
		todaySales.add(sale);
	}

	private void giveBack(double amount, CashierSession session) {
		ReturnHeader back = new ReturnHeader();
		back.setTotalReturnAmount(amount);
		back.setCashierSession(session);
		todayReturns.add(back);
	}

	private void assertHidden(DashboardTodayDTO stats, long tickets, long returned, long openSessions) {
		assertNull(stats.getTodaySalesAmount());
		assertNull(stats.getTodayReturnsAmount());
		assertEquals(Boolean.TRUE, stats.getAmountsHidden());
		assertEquals(tickets, stats.getTodaySalesCount());
		assertEquals(returned, stats.getTodayReturnsCount());
		assertEquals(openSessions, stats.getOpenSessionsCount());
		assertEquals(2L, stats.getPendingTicketsCount());
	}

	private void assertSent(DashboardTodayDTO stats, double salesAmount, double returnsAmount) {
		assertEquals(salesAmount, stats.getTodaySalesAmount());
		assertEquals(returnsAmount, stats.getTodayReturnsAmount());
		assertNull(stats.getAmountsHidden(), "no field added when the amounts are sent");
	}

	@Test
	@DisplayName("Without the right, a session open now: the two amounts are not sent, the counts stay")
	void openSession() {
		right(false);
		CashierSession opened = session(SessionStatus.OPENED);
		open.add(opened);
		sale(120.5, opened);
		sale(30, opened);
		giveBack(10, opened);
		assertHidden(service.getTodayStats(), 2, 1, 1);
	}

	@Test
	@DisplayName("Without the right, an open session with no ticket yet: hidden all the same (0 would become its sales)")
	void openSessionNoTicket() {
		right(false);
		open.add(session(SessionStatus.OPENED));
		assertHidden(service.getTodayStats(), 0, 0, 1);
	}

	@Test
	@DisplayName("Without the right, a session of the day closed by its cashier and not yet by the responsible: hidden,"
			+ " by its ticket or by its return alone")
	void closedNotFinally() {
		right(false);
		sale(50, session(SessionStatus.TERMINATED));
		sale(70, session(SessionStatus.CLOSED));
		assertHidden(service.getTodayStats(), 2, 0, 0);

		todaySales.clear();
		sale(50, session(SessionStatus.TERMINATED));
		giveBack(5, session(SessionStatus.CLOSED));
		assertHidden(service.getTodayStats(), 1, 1, 0);
	}

	@Test
	@DisplayName("Without the right, every session of the day finally closed: the amounts are sent as before")
	void allFinallyClosed() {
		right(false);
		CashierSession morning = session(SessionStatus.TERMINATED);
		sale(50, morning);
		sale(70.25, session(SessionStatus.TERMINATED));
		giveBack(5, morning);
		assertSent(service.getTodayStats(), 120.25, 5.0);
	}

	@Test
	@DisplayName("Without the right, nothing today and no open session: zeros; a document without a session hides nothing")
	void nothingToHide() {
		right(false);
		assertSent(service.getTodayStats(), 0.0, 0.0);
		sale(12, null);
		giveBack(2, null);
		assertSent(service.getTodayStats(), 12.0, 2.0);
	}

	@Test
	@DisplayName("With the right nothing changes: the amounts with an open session and a session not finally closed")
	void withTheRight() {
		right(true);
		CashierSession opened = session(SessionStatus.OPENED);
		open.add(opened);
		sale(120.5, opened);
		sale(70, session(SessionStatus.CLOSED));
		giveBack(10, opened);
		DashboardTodayDTO stats = service.getTodayStats();
		assertSent(stats, 190.5, 10.0);
		assertEquals(2L, stats.getTodaySalesCount());
		assertEquals(1L, stats.getOpenSessionsCount());
	}

	@Test
	@DisplayName("The answer: amountsHidden only when hidden, the amounts null then; the fields of before otherwise")
	void json() throws Exception {
		ObjectMapper mapper = new ObjectMapper();
		right(false);
		sale(12, session(SessionStatus.TERMINATED));
		JsonNode sent = mapper.readTree(mapper.writeValueAsString(service.getTodayStats()));
		assertFalse(sent.has("amountsHidden"));
		assertEquals(12.0, sent.get("todaySalesAmount").asDouble());
		List<String> fields = new ArrayList<>();
		sent.fieldNames().forEachRemaining(fields::add);
		assertEquals(Arrays.asList("todaySalesCount", "todaySalesAmount", "openSessionsCount", "todayReturnsCount",
				"todayReturnsAmount", "pendingTicketsCount"), fields);

		open.add(session(SessionStatus.OPENED));
		JsonNode hidden = mapper.readTree(mapper.writeValueAsString(service.getTodayStats()));
		assertTrue(hidden.get("amountsHidden").asBoolean());
		assertTrue(hidden.get("todaySalesAmount").isNull());
		assertTrue(hidden.get("todayReturnsAmount").isNull());
		assertEquals(1, hidden.get("todaySalesCount").asInt());
	}

	@Test
	@DisplayName("The rule: hidden without the right while a session of the day is OPENED or CLOSED")
	void rule() {
		assertTrue(SessionAmounts.dayHidden(false, Arrays.asList(SessionStatus.TERMINATED, SessionStatus.OPENED)));
		assertTrue(SessionAmounts.dayHidden(false, Arrays.asList(SessionStatus.CLOSED)));
		assertFalse(SessionAmounts.dayHidden(false, Arrays.asList(SessionStatus.TERMINATED, SessionStatus.TERMINATED)));
		assertFalse(SessionAmounts.dayHidden(false, new ArrayList<>()));
		assertFalse(SessionAmounts.dayHidden(true, Arrays.asList(SessionStatus.OPENED, SessionStatus.CLOSED)));
	}
}
