package com.digithink.zsretail.store.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.erp.model.PaymentHeader;
import com.digithink.zsretail.store.erp.model.PaymentLine;
import com.digithink.zsretail.store.erp.repository.PaymentHeaderRepository;
import com.digithink.zsretail.store.erp.repository.PaymentLineRepository;

/**
 * 3.6.0 test round of 2026-12-05: the payment method change of one ticket rebuilds only the rows that differ, in one
 * pass in memory ({@link SessionExportService#rebuildPaymentRowsForTicket}), and gives the rows of the full rebuild
 * ({@link SessionExportService#rebuildSessionPaymentRows(CashierSession, SalesHeader)}), row by row. Each case builds the
 * same session twice (rows made after each sale, as the till makes them), applies the same change to both, then runs
 * the new rebuild on one and the full rebuild on the other.
 */
class SessionExportTicketRebuildTest {

	/** One session and its rows in memory, the real SessionExportService over them. */
	private static final class World {
		final List<SalesHeader> sales = new ArrayList<>();
		final List<Payment> payments = new ArrayList<>();
		final List<PaymentHeader> headers = new ArrayList<>();
		final List<PaymentLine> lines = new ArrayList<>();
		long nextId = 1;
		final CashierSession session = new CashierSession();
		final Customer passenger = customer("PASSAGER");
		final Customer member = customer("C-0042");
		final PaymentMethod cash = method("CLIENT_ESPECES", PaymentMethodType.CLIENT_ESPECES, true);
		final PaymentMethod tpe = method("CLIENT_TPE", PaymentMethodType.CLIENT_TPE, true);
		final PaymentMethod cheque = method("CLIENT_CHEQUE", PaymentMethodType.CLIENT_CHEQUE, true);
		final PaymentMethod pluxee = method("CARTE_PLUXEE", null, true);
		final PaymentMethod notSent = method("BON_INTERNE", null, false);
		final SessionExportService service;

		World() {
			session.setId(nextId++);
			session.setSessionNumber("SESSION261128001");
			session.setStatus(SessionStatus.OPENED);
			session.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);

			CashierSessionRepository sessionRepository = mock(CashierSessionRepository.class);
			when(sessionRepository.findByIdForUpdate(any())).thenAnswer(i -> Optional.of(session));
			SalesHeaderRepository salesRepository = mock(SalesHeaderRepository.class);
			when(salesRepository.findByCashierSession(any())).thenAnswer(i -> new ArrayList<>(sales));
			PaymentRepository paymentRepository = mock(PaymentRepository.class);
			when(paymentRepository.findBySalesHeader(any())).thenAnswer(i -> payments.stream()
					.filter(p -> p.getSalesHeader() == i.getArgument(0)).collect(Collectors.toList()));
			when(paymentRepository.findByCashierSession(any(), any())).thenAnswer(i -> {
				List<?> excluded = i.getArgument(1);
				return payments.stream().filter(p -> !excluded.contains(p.getSalesHeader().getStatus()))
						.collect(Collectors.toList());
			});
			PaymentHeaderRepository headerRepository = mock(PaymentHeaderRepository.class);
			when(headerRepository.findByCashierSession(any())).thenAnswer(i -> new ArrayList<>(headers));
			when(headerRepository.save(any(PaymentHeader.class))).thenAnswer(i -> {
				PaymentHeader header = i.getArgument(0);
				if (header.getId() == null) {
					header.setId(nextId++);
					headers.add(header);
				}
				return header;
			});
			doAnswer(i -> headers.removeAll((List<?>) i.getArgument(0))).when(headerRepository).deleteAll(any());
			PaymentLineRepository lineRepository = mock(PaymentLineRepository.class);
			when(lineRepository.findByPaymentHeader(any())).thenAnswer(i -> lines.stream()
					.filter(l -> l.getPaymentHeader() == i.getArgument(0)).collect(Collectors.toList()));
			when(lineRepository.save(any(PaymentLine.class))).thenAnswer(i -> {
				PaymentLine line = i.getArgument(0);
				if (line.getId() == null) {
					line.setId(nextId++);
					lines.add(line);
				}
				return line;
			});
			doAnswer(i -> lines.removeAll((List<?>) i.getArgument(0))).when(lineRepository).deleteAll(any());
			service = new SessionExportService(null, sessionRepository, mock(GeneralSetupService.class), salesRepository,
					mock(ReturnHeaderRepository.class), paymentRepository, headerRepository, lineRepository, null, null);
		}

		private static Customer customer(String code) {
			Customer customer = new Customer();
			customer.setCustomerCode(code);
			return customer;
		}

		private static PaymentMethod method(String code, PaymentMethodType type, boolean sendToErp) {
			PaymentMethod method = new PaymentMethod();
			method.setCode(code);
			method.setName(code);
			method.setType(type);
			method.setSendToErp(sendToErp);
			return method;
		}

		/** A sale of the session, its payments, then its rows as the till makes them after the sale. */
		SalesHeader sell(String number, Customer customer, double change, int day, Object... methodAndAmount) {
			SalesHeader sale = new SalesHeader();
			sale.setId(nextId++);
			sale.setSalesNumber(number);
			sale.setCashierSession(session);
			sale.setCustomer(customer);
			sale.setStatus(TransactionStatus.COMPLETED);
			sale.setChangeAmount(change);
			sales.add(sale);
			List<Payment> salePayments = new ArrayList<>();
			for (int i = 0; i < methodAndAmount.length; i += 2) {
				Payment payment = new Payment();
				payment.setId(nextId++);
				payment.setSalesHeader(sale);
				payment.setPaymentMethod((PaymentMethod) methodAndAmount[i]);
				payment.setTotalAmount((Double) methodAndAmount[i + 1]);
				payment.setPaymentDate(LocalDateTime.of(2026, 11, day, 10, 0));
				if (methodAndAmount[i] == cheque) {
					payment.setTitleNumber("CHQ-" + number);
					payment.setDueDate(LocalDateTime.of(2026, 12, day, 0, 0).toLocalDate());
					payment.setDrawerName("Tireur " + number);
				}
				payments.add(payment);
				salePayments.add(payment);
			}
			service.createPaymentHeadersAndLinesAsync(salePayments, sale);
			return sale;
		}

		/** The session of every case: several days, two customers and one without, every kind of method. */
		static World session() {
			World w = new World();
			w.sell("T-001", w.passenger, 1.250, 28, w.cash, 21.25);
			w.sell("T-002", w.passenger, 0.0, 28, w.tpe, 45.10);
			w.sell("T-003", w.member, 0.5, 28, w.cash, 10.5, w.pluxee, 12.0);
			w.sell("T-004", w.passenger, 0.0, 29, w.cheque, 80.0);
			w.sell("T-005", w.passenger, 0.0, 29, w.notSent, 15.0);
			w.sell("T-006", w.member, 2.0, 30, w.cash, 52.0, w.tpe, 10.0);
			w.sell("T-007", null, 0.0, 30, w.tpe, 9.9, w.cash, 3.3);
			w.sell("T-008", w.passenger, 0.0, 1, w.cash, 25231.872); // 1 December: a later post date
			w.sell("T-009", w.passenger, 0.0, 1, w.cheque, 30.0, w.cash, 0.123);
			w.sell("T-010", w.member, 0.0, 1, w.pluxee, 7.7);
			return w;
		}

		SalesHeader sale(String number) {
			return sales.stream().filter(s -> number.equals(s.getSalesNumber())).findFirst().get();
		}

		/** The change of a ticket's payment, as SalesHeaderService.changePaymentMethod applies it (the change too). */
		SalesHeader change(String number, String fromCode, String toCode, double newChange) {
			SalesHeader sale = sale(number);
			Payment payment = payments.stream()
					.filter(p -> p.getSalesHeader() == sale && fromCode.equals(p.getPaymentMethod().getCode()))
					.findFirst().get();
			payment.setPaymentMethod(Arrays.asList(cash, tpe, cheque, pluxee, notSent).stream()
					.filter(m -> toCode.equals(m.getCode())).findFirst().get());
			sale.setChangeAmount(newChange);
			return sale;
		}

		PaymentHeader header(String paymentClass) {
			return headers.stream().filter(h -> paymentClass.equals(h.getPaymentClass())).findFirst().orElse(null);
		}

		/** Every export row, ids aside: one per header, one per line (with its class), sorted. */
		List<String> rows() {
			List<String> rows = new ArrayList<>();
			for (PaymentHeader h : headers) {
				rows.add("H|" + h.getPaymentClass() + "|" + h.getPostDate() + "|" + h.getSynchronizationStatus() + "|"
						+ h.getErpNo());
			}
			for (PaymentLine l : lines) {
				rows.add("L|" + l.getPaymentHeader().getPaymentClass() + "|" + PaymentRowsPlan.key(l));
			}
			rows.sort(null);
			return rows;
		}
	}

	/** The same change on two copies: the new rebuild on one, the full rebuild on the other, the rows compared. */
	private static World compare(String number, String fromCode, String toCode, double newChange,
			Consumer<World> checks) {
		World targeted = World.session();
		World full = World.session();
		List<String> before = targeted.rows();
		targeted.service.rebuildPaymentRowsForTicket(targeted.session,
				targeted.change(number, fromCode, toCode, newChange));
		full.service.rebuildSessionPaymentRows(full.session, full.change(number, fromCode, toCode, newChange));

		List<String> expected = full.rows();
		List<String> actual = targeted.rows();
		assertEquals(expected.size(), actual.size(), "as many rows as the full rebuild");
		for (int i = 0; i < expected.size(); i++) {
			assertEquals(expected.get(i), actual.get(i), "row " + i);
		}
		assertNotEquals(before, actual, "the change moved the rows");
		checks.accept(targeted);
		return targeted;
	}

	@Test
	@DisplayName("Cash to card on a ticket with change: the customer's cash total and the card class; cheque and Pluxee untouched")
	void cashToCard() {
		World w = World.session();
		PaymentHeader chequeBefore = w.header("CLIENT_CHEQUE");
		PaymentHeader pluxeeBefore = w.header("CARTE_PLUXEE");
		w.service.rebuildPaymentRowsForTicket(w.session, w.change("T-006", "CLIENT_ESPECES", "CLIENT_TPE", 0.0));
		assertSame(chequeBefore, w.header("CLIENT_CHEQUE"), "a class the ticket is not in is not written again");
		assertSame(pluxeeBefore, w.header("CARTE_PLUXEE"));
		compare("T-006", "CLIENT_ESPECES", "CLIENT_TPE", 0.0, x -> {
		});
	}

	@Test
	@DisplayName("Card to cash, the change recomputed: the same rows as the full rebuild")
	void cardToCash() {
		compare("T-002", "CLIENT_TPE", "CLIENT_ESPECES", 0.4, w -> assertTrue(w.header("CLIENT_TPE") != null));
	}

	@Test
	@DisplayName("A method not sent to a cheque: the ticket that had no row gets its line")
	void notSentToCheque() {
		compare("T-005", "BON_INTERNE", "CLIENT_CHEQUE", 0.0,
				w -> assertEquals(3, w.lines.stream()
						.filter(l -> "CLIENT_CHEQUE".equals(l.getPaymentHeader().getPaymentClass())).count()));
	}

	@Test
	@DisplayName("Cash to a method not sent: the customer's cash total less this ticket, as in the full rebuild")
	void cashToNotSent() {
		compare("T-008", "CLIENT_ESPECES", "BON_INTERNE", 0.0, w -> {
		});
	}

	@Test
	@DisplayName("Pluxee to a cheque on a mixed ticket; the last Pluxee payment of a class changed: the class goes")
	void classEmptied() {
		compare("T-003", "CARTE_PLUXEE", "CLIENT_CHEQUE", 0.5, w -> {
		});
		World w = World.session();
		w.change("T-003", "CARTE_PLUXEE", "CLIENT_CHEQUE", 0.5);
		w.service.rebuildPaymentRowsForTicket(w.session, w.change("T-010", "CARTE_PLUXEE", "CLIENT_TPE", 0.0));
		World full = World.session();
		full.change("T-003", "CARTE_PLUXEE", "CLIENT_CHEQUE", 0.5);
		full.service.rebuildSessionPaymentRows(full.session, full.change("T-010", "CARTE_PLUXEE", "CLIENT_TPE", 0.0));
		assertEquals(full.rows(), w.rows(), "two changes, the rows of the full rebuild");
		assertEquals(null, w.header("CARTE_PLUXEE"), "no Pluxee payment left: no Pluxee header");
	}

	@Test
	@DisplayName("A session with a synchronised header: refused as before, nothing written")
	void synchronisedRefused() {
		World w = World.session();
		w.header("CLIENT_TPE").setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
		List<String> before = w.rows();
		SalesHeader changed = w.change("T-002", "CLIENT_TPE", "CLIENT_ESPECES", 0.0);
		assertThrows(IllegalStateException.class, () -> w.service.rebuildPaymentRowsForTicket(w.session, changed));
		assertEquals(before, w.rows());
		assertFalse(w.headers.isEmpty());
	}
}
