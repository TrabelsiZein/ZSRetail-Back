package com.digithink.zsretail.store.service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;

/**
 * 3.6.0 (ZEN), a convention's accepted payment methods at the sale's save (docs/modules/conventions.md, "Accepted payment
 * methods"): a ticket carrying a card whose convention lists methods is paid with those methods only, every payment line
 * (a mixed payment too; a scanned-tickets method is one line here, whatever its tickets). Refused, nothing written:
 * CONVENTION_SALE_PAYMENT_METHOD (409, conventionCode, conventionName, paymentMethodCode, paymentMethodName), the
 * till's sentence by its code.
 * <ul>
 * <li>Called by SalesHeaderService with the card's convention as ConventionSaleCheck judged it (the sale, the held ticket
 * paid, the split payment of a held table ticket), right after that check, before anything is written.</li>
 * <li>A ticket without a card (or the module off: ConventionSaleCheck's NONE) is never touched: no query.</li>
 * <li>An empty list: every method, one query (the codes on their primary key).</li>
 * <li>Loyalty points are no payment line: never judged here (Zein, 2026-12-04: allowed whatever the list says).</li>
 * <li>A line without a method or with a method that does not exist is left to the payments' own refusal.</li>
 * </ul>
 */
@Service
public class ConventionPaymentMethodCheck {

	public static final String REFUSED = "CONVENTION_SALE_PAYMENT_METHOD";

	private final ConventionRepository conventions;
	private final PaymentMethodRepository paymentMethods;

	@Autowired
	public ConventionPaymentMethodCheck(ConventionRepository conventions, PaymentMethodRepository paymentMethods) {
		this.conventions = conventions;
		this.paymentMethods = paymentMethods;
	}

	/**
	 * conventionId: the card's convention (null: no card, nothing judged); paymentMethodIds: the ticket's payment lines'
	 * methods, in their order.
	 */
	public void check(Long conventionId, Collection<Long> paymentMethodIds) {
		if (conventionId == null || paymentMethodIds == null || paymentMethodIds.isEmpty()) {
			return;
		}
		List<String> accepted = conventions.findAcceptedPaymentMethodCodes(conventionId);
		if (accepted.isEmpty()) {
			return; // every method, as before
		}
		Set<Long> distinct = new LinkedHashSet<>(paymentMethodIds);
		for (Long id : distinct) {
			PaymentMethod method = id == null ? null : paymentMethods.findById(id).orElse(null);
			if (method != null && !ConventionPaymentMethods.accepts(accepted, method.getCode())) {
				Convention convention = conventions.findById(conventionId).orElse(null);
				String code = convention != null ? convention.getCode() : String.valueOf(conventionId);
				String name = convention != null ? convention.getName() : code;
				throw new ConventionSaleRefusal(REFUSED, "The payment method " + method.getName() + " (" + method.getCode()
						+ ") is not accepted for the convention " + name + ".", "conventionCode", code, "conventionName", name,
						"paymentMethodCode", method.getCode(), "paymentMethodName", method.getName());
			}
		}
	}
}
