package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.store.dto.ChangePaymentMethodRequestDTO;
import com.digithink.zsretail.store.erp.service.SessionExportService;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.model.PaymentChangeLog;
import com.digithink.zsretail.store.repository.PaymentChangeLogRepository;

/**
 * 3.6.0 (ZEN): the admin's "change payment method" on a saved ticket (ENABLE_PAYMENT_METHOD_CHANGE) refuses a method the
 * ticket's convention does not accept, with the sale's reason CONVENTION_SALE_PAYMENT_METHOD, before anything is
 * written; a ticket without a convention, or a convention with an empty list, is changed as before. The real
 * changePaymentMethod with the real ConventionPaymentMethodCheck, over in-memory repositories.
 */
class ConventionPaymentMethodChangeTest {

	private static final long CASH_ID = 1L;
	private static final long TPE_ID = 2L;
	private static final long RESTO_ID = 3L;
	private static final long VOUCHER_ID = 4L;
	private static final long CONVENTION_ID = 9L;

	private final SalesHeaderService sales = new SalesHeaderService();
	private final Map<Long, PaymentMethod> methods = new HashMap<>();
	private final List<PaymentChangeLog> audits = new ArrayList<>();
	private final CashierSession session = new CashierSession();
	private final SalesHeader ticket = new SalesHeader();
	private final Payment payment = new Payment();
	/** The convention's accepted method codes (empty: every method). */
	private List<String> accepted = Arrays.asList("ESP", "TPE");
	private int codeQueries;

	@BeforeEach
	void setUp() {
		method(CASH_ID, "ESP", PaymentMethodType.CLIENT_ESPECES);
		method(TPE_ID, "TPE", PaymentMethodType.CLIENT_TPE);
		method(RESTO_ID, "TICKET-RESTO", null);
		method(VOUCHER_ID, "BON", PaymentMethodType.RETURN_VOUCHER);

		session.setId(7L);
		session.setStatus(SessionStatus.OPENED);
		session.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		ticket.setId(100L);
		ticket.setSalesNumber("T100");
		ticket.setStatus(TransactionStatus.COMPLETED);
		ticket.setCashierSession(session);
		ticket.setTotalAmount(50.0);
		ticket.setConventionId(CONVENTION_ID);
		payment.setId(200L);
		payment.setSalesHeader(ticket);
		payment.setPaymentMethod(methods.get(CASH_ID));
		payment.setTotalAmount(50.0);

		set(sales, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "admin";
			}
		});
		set(sales, SalesHeaderService.class, "generalSetupRepository", proxy(GeneralSetupRepository.class, (m, a) -> {
			if (!"findByCode".equals(m)) return UNHANDLED;
			if (!"ENABLE_PAYMENT_METHOD_CHANGE".equals(a[0])) return Optional.empty();
			GeneralSetup row = new GeneralSetup();
			row.setCode("ENABLE_PAYMENT_METHOD_CHANGE");
			row.setValeur("true");
			return Optional.of(row);
		}));
		set(sales, SalesHeaderService.class, "salesHeaderRepository", proxy(SalesHeaderRepository.class, (m, a) -> {
			switch (m) {
				case "findById": return ticket.getId().equals(a[0]) ? Optional.of(ticket) : Optional.empty();
				case "save": return a[0];
				default: return UNHANDLED;
			}
		}));
		set(sales, SalesHeaderService.class, "cashierSessionRepository", proxy(CashierSessionRepository.class, (m, a) ->
				"findByIdForUpdate".equals(m) ? Optional.of(session) : UNHANDLED));
		set(sales, SalesHeaderService.class, "paymentService", new PaymentService() {
			@Override
			public Optional<Payment> findById(Long id) {
				return payment.getId().equals(id) ? Optional.of(payment) : Optional.empty();
			}

			@Override
			public Payment save(Payment p) {
				return p;
			}
		});
		PaymentMethodRepository methodRepository = proxy(PaymentMethodRepository.class, (m, a) ->
				"findById".equals(m) ? Optional.ofNullable(methods.get(a[0])) : UNHANDLED);
		set(sales, SalesHeaderService.class, "paymentMethodRepository", methodRepository);
		set(sales, SalesHeaderService.class, "paymentRepository", proxy(PaymentRepository.class, (m, a) ->
				"findBySalesHeader".equals(m) ? Collections.singletonList(payment) : UNHANDLED));
		set(sales, SalesHeaderService.class, "sessionExportService",
				new SessionExportService(null, null, null, null, null, null, null, null, null, null) {
					@Override
					public void rebuildPaymentRowsForTicket(CashierSession s, SalesHeader changedTicket) {
						// no ERP here
					}
				});
		set(sales, SalesHeaderService.class, "paymentChangeLogRepository", proxy(PaymentChangeLogRepository.class,
				(m, a) -> {
					if (!"save".equals(m)) return UNHANDLED;
					audits.add((PaymentChangeLog) a[0]);
					return a[0];
				}));

		Convention zen = new Convention();
		zen.setId(CONVENTION_ID);
		zen.setCode("ZEN-STAFF");
		zen.setName("Personnel ZEN");
		ConventionRepository conventions = proxy(ConventionRepository.class, (m, a) -> {
			switch (m) {
				case "findAcceptedPaymentMethodCodes":
					codeQueries++;
					return accepted;
				case "findById":
					return CONVENTION_ID == (Long) a[0] ? Optional.of(zen) : Optional.empty();
				default:
					return UNHANDLED;
			}
		});
		set(sales, SalesHeaderService.class, "conventionPaymentMethodCheck",
				new ConventionPaymentMethodCheck(conventions, methodRepository));
	}

	@Test
	@DisplayName("A method the ticket's convention does not accept: CONVENTION_SALE_PAYMENT_METHOD, nothing written")
	void refusedMethod() throws Exception {
		ConventionSaleRefusal refused = assertThrows(ConventionSaleRefusal.class,
				() -> sales.changePaymentMethod(ticket.getId(), request(RESTO_ID), null));
		assertEquals(ConventionPaymentMethodCheck.REFUSED, refused.getCode());
		assertEquals("ZEN-STAFF", refused.getParams().get("conventionCode"));
		assertEquals("TICKET-RESTO", refused.getParams().get("paymentMethodCode"));
		assertSame(methods.get(CASH_ID), payment.getPaymentMethod(), "the payment unchanged");
		assertTrue(audits.isEmpty(), "no change logged");

		sales.changePaymentMethod(ticket.getId(), request(TPE_ID), null); // an accepted one goes through
		assertSame(methods.get(TPE_ID), payment.getPaymentMethod());
		assertEquals(1, audits.size());
	}

	@Test
	@DisplayName("A ticket without a convention: changed as before, the convention never asked")
	void ticketWithoutConvention() throws Exception {
		ticket.setConventionId(null);
		sales.changePaymentMethod(ticket.getId(), request(RESTO_ID), null);
		assertSame(methods.get(RESTO_ID), payment.getPaymentMethod());
		assertEquals(1, audits.size());
		assertEquals(0, codeQueries, "no query without a convention");
	}

	@Test
	@DisplayName("A convention with an empty list: every method, changed as before")
	void conventionWithEmptyList() throws Exception {
		accepted = Collections.emptyList();
		sales.changePaymentMethod(ticket.getId(), request(RESTO_ID), null);
		assertSame(methods.get(RESTO_ID), payment.getPaymentMethod());
		assertEquals(1, audits.size());
		assertEquals(1, codeQueries);
	}

	@Test
	@DisplayName("3.7.0, exchange 1d: the exchange's credit row is never changed (EXCHANGE_CREDIT_PAYMENT_LOCKED)")
	void exchangeCreditLocked() {
		ticket.setConventionId(null);
		ticket.setExchangeReturnId(5L);
		payment.setPaymentMethod(methods.get(VOUCHER_ID));
		payment.setExchangeCredit(Boolean.TRUE);
		ExchangeRefusal refused = assertThrows(ExchangeRefusal.class,
				() -> sales.changePaymentMethod(ticket.getId(), request(CASH_ID), null));
		assertEquals(ExchangeRefusal.CREDIT_PAYMENT_LOCKED, refused.getCode());
		assertEquals(409, refused.getStatus());
		assertSame(methods.get(VOUCHER_ID), payment.getPaymentMethod());
		assertTrue(audits.isEmpty());
	}

	@Test
	@DisplayName("3.7.0, exchange 1d: an exchange ticket's other row never becomes a voucher; changed otherwise as before")
	void exchangeTicketToVoucher() throws Exception {
		ticket.setConventionId(null);
		ticket.setExchangeReturnId(5L);
		ExchangeRefusal refused = assertThrows(ExchangeRefusal.class,
				() -> sales.changePaymentMethod(ticket.getId(), request(VOUCHER_ID), null));
		assertEquals(ExchangeRefusal.CREDIT_PAYMENT_LOCKED, refused.getCode());
		sales.changePaymentMethod(ticket.getId(), request(TPE_ID), null);
		assertSame(methods.get(TPE_ID), payment.getPaymentMethod());
	}

	private ChangePaymentMethodRequestDTO request(long methodId) {
		ChangePaymentMethodRequestDTO request = new ChangePaymentMethodRequestDTO();
		request.setPaymentId(payment.getId());
		request.setNewPaymentMethodId(methodId);
		request.setReason("test");
		return request;
	}

	private void method(long id, String code, PaymentMethodType type) {
		PaymentMethod method = new PaymentMethod();
		method.setId(id);
		method.setCode(code);
		method.setName(code);
		method.setType(type);
		method.setActive(true);
		methods.put(id, method);
	}
}
