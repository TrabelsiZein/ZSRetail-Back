package com.digithink.zsretail.store.service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;

/**
 * 3.12.0: the credit of an exchange is not money to count (docs/roadmap/exchange.md; docs/modules/cash-sessions.md, "The
 * credit of an exchange"). The payment made with the exchange's own voucher carries its own mark
 * ({@link Payment#getExchangeCredit()}), whatever its method, "Bon de Retour" as a paper voucher's: no paper goes in the
 * drawer, so it is neither expected nor counted, in no difference, and shown as an information. A real paper voucher has
 * no mark and stays expected and counted.
 */
public final class ExchangeCredits {

	private ExchangeCredits() {
	}

	/** This payment is the credit of its ticket's exchange. */
	public static boolean is(Payment payment) {
		return payment != null && Boolean.TRUE.equals(payment.getExchangeCredit());
	}

	/** The credits' total among these payments. */
	public static double total(Collection<Payment> payments) {
		return payments.stream().filter(p -> is(p) && p.getTotalAmount() != null).mapToDouble(Payment::getTotalAmount).sum();
	}

	/** The methods that took credits of exchanges and no other payment: nothing of them is in the drawer. */
	public static Set<Long> onlyMethodIds(Collection<Payment> payments) {
		Set<Long> credits = new LinkedHashSet<>();
		Set<Long> others = new LinkedHashSet<>();
		for (Payment payment : payments) {
			PaymentMethod method = payment.getPaymentMethod();
			if (method != null) {
				(is(payment) ? credits : others).add(method.getId());
			}
		}
		credits.removeAll(others);
		return credits;
	}
}
