package com.digithink.zsretail.store.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;

import lombok.Value;

/**
 * 3.11.0 (ZEN): the system amounts the till shows at the count, for the payment methods ticked "show the system amount at
 * the count" ({@link PaymentMethod#showsSystemAmountAtCount()}), never cash. The rule of the session's details
 * (CashierSessionService.getSessionDetails), the same figures: a method's payments in the session (PENDING and CANCELLED
 * left out); a scanned-tickets method, its tickets' number and face total (what the cashier declares). The methods: the
 * ticked ones that are active or took a payment in the session, in the till's order. 3.12.0: the credit of an exchange is
 * not money to count ({@link ExchangeCredits}): in no amount, and a method that took nothing else has no row.
 */
@Service
public class SessionSystemAmounts {

	/** The comparison at the closing: an amount changed by more than half a millime. */
	static final double MILLIME = 0.0005;

	private final PaymentRepository paymentRepository;
	private final ScannedTicketPaymentRepository scannedTicketPaymentRepository;
	private final PaymentMethodRepository paymentMethodRepository;

	public SessionSystemAmounts(PaymentRepository paymentRepository,
			ScannedTicketPaymentRepository scannedTicketPaymentRepository, PaymentMethodRepository paymentMethodRepository) {
		this.paymentRepository = paymentRepository;
		this.scannedTicketPaymentRepository = scannedTicketPaymentRepository;
		this.paymentMethodRepository = paymentMethodRepository;
	}

	/** One method's system amount: the face total and the number of tickets for a scanned-tickets method (else null). */
	@Value
	public static class Row {
		Long paymentMethodId;
		String code;
		String name;
		boolean scanned;
		double systemAmount;
		Long ticketCount;
	}

	/** What the cashier declared of one method at the closing, against its system amount. */
	@Value
	public static class Change {
		String name;
		boolean scanned;
		double systemAmount;
		Long systemCount;
		double declaredAmount;
		Long declaredCount;
	}

	/** The rows of a session; empty when no method is ticked (nothing read then). */
	public List<Row> of(CashierSession session) {
		List<PaymentMethod> ticked = new ArrayList<>();
		for (PaymentMethod method : paymentMethodRepository.findAll()) {
			if (method.showsSystemAmountAtCount()) {
				ticked.add(method);
			}
		}
		if (ticked.isEmpty()) {
			return new ArrayList<>();
		}
		List<TransactionStatus> excluded = Arrays.asList(TransactionStatus.PENDING, TransactionStatus.CANCELLED);
		Map<Long, Double> paid = new LinkedHashMap<>();
		List<Payment> payments = paymentRepository.findByCashierSession(session, excluded);
		Set<Long> creditsOnly = ExchangeCredits.onlyMethodIds(payments);
		for (Payment payment : payments) {
			if (payment.getPaymentMethod() != null && !ExchangeCredits.is(payment)) {
				paid.merge(payment.getPaymentMethod().getId(),
						payment.getTotalAmount() != null ? payment.getTotalAmount() : 0.0, Double::sum);
			}
		}
		Map<String, ScannedTicketsSummary.Method> scannedTickets = null;
		ticked.sort(Comparator.comparing((PaymentMethod m) -> m.getDisplayOrder() != null ? m.getDisplayOrder() : 0)
				.thenComparing(PaymentMethod::getId, Comparator.nullsLast(Comparator.naturalOrder())));
		List<Row> rows = new ArrayList<>();
		for (PaymentMethod method : ticked) {
			if (creditsOnly.contains(method.getId())
					|| (!Boolean.TRUE.equals(method.getActive()) && !paid.containsKey(method.getId()))) {
				continue;
			}
			if (ScannedTicketsSummary.isScanned(method)) {
				if (scannedTickets == null) {
					scannedTickets = ScannedTicketsSummary
							.byMethodCode(scannedTicketPaymentRepository.findByCashierSession(session, excluded));
				}
				ScannedTicketsSummary.Method tickets = scannedTickets.get(method.getCode());
				rows.add(new Row(method.getId(), method.getCode(), method.getName(), true,
						tickets == null ? 0.0 : Quantities.roundAmount(tickets.getFace().doubleValue()),
						tickets == null ? 0L : tickets.getCount()));
			} else {
				rows.add(new Row(method.getId(), method.getCode(), method.getName(), false,
						Quantities.roundAmount(paid.getOrDefault(method.getId(), 0.0)), null));
			}
		}
		return rows;
	}

	/**
	 * The cashier's closing: each shown method whose amount declared (the count lines of its id; none: 0) is not its system
	 * amount, or for a scanned-tickets method whose number of tickets is not; empty when nothing changed. {@code lines}: the
	 * request's count lines, each with its total (a scanned-tickets row, its face total) already computed.
	 */
	public List<Change> changedAtClosing(CashierSession session, Collection<DeclaredLine> lines) {
		List<Change> changes = new ArrayList<>();
		for (Row row : of(session)) {
			double declared = 0.0;
			long count = 0L;
			for (DeclaredLine line : lines) {
				if (row.getPaymentMethodId().equals(line.getPaymentMethodId())) {
					declared += line.getTotal();
					count += line.getQuantity() != null ? line.getQuantity() : 0;
				}
			}
			declared = Quantities.roundAmount(declared);
			boolean amountChanged = Math.abs(declared - row.getSystemAmount()) > MILLIME;
			boolean countChanged = row.isScanned() && count != row.getTicketCount();
			if (amountChanged || countChanged) {
				changes.add(new Change(row.getName(), row.isScanned(), row.getSystemAmount(), row.getTicketCount(),
						declared, row.isScanned() ? count : null));
			}
		}
		return changes;
	}

	/** One count line of the closing: its method, its total, its quantity (the number of tickets of a scanned row). */
	@Value
	public static class DeclaredLine {
		Long paymentMethodId;
		double total;
		Integer quantity;
	}
}
