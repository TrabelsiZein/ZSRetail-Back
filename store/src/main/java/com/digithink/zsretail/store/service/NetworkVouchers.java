package com.digithink.zsretail.store.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ForeignVoucherDTO;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.service.ForeignVouchers;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, parts 3d + 3e (docs/roadmap/exchange.md "Part 3d + 3e"): the vouchers between stores at the
 * till, while the store takes part ({@link ForeignVouchers#on()}, read at each question). Switch off: nothing is read,
 * no call is made, the till works as before.
 * <ul>
 * <li>3d, another store's voucher (a number not in this database): {@link #validate} asks the head office and answers
 * the issuing store and the rest; at the sale nothing is debited here, the head office holds the amount at the end of
 * the sale ({@link #holdForSale}); refused or not answered, the sale is refused (nothing written).</li>
 * <li>3e, this store's own voucher: the local checks and debit as before, then the head office holds the amount too, its
 * rest winning over the local balance (a hold above it refused); the head office offline, too slow, or without the
 * voucher yet (not arrived, unknown): lenient, the local balance used, the payment without its store code and one event
 * VOUCHER_NOT_CHECKED. An old number (no store code) open in two stores is refused as ambiguous.</li>
 * <li>An exchange's own credit voucher (made and spent in one transaction) never calls the head office.</li>
 * </ul>
 * The hold is the last step of the sale method (SalesHeaderService completeSale and completePendingSale), so in an
 * exchange it comes before step 2's call 2 (the head office saving a return of another store's ticket); one hold per
 * voucher with the sum of its payments, keyed (this store, sale number, voucher). After any rollback every hold tried
 * is released, best effort (after the transaction; a failure leaves a HOLD the head office lists, part 3f). Counting
 * (decision 1): a use held at the head office is counted there; its amount is added to the voucher's
 * checkedUsedAmount, which the return's copy and the snapshot leave out of what they report.
 * <p>
 * Refusals are {@link ExchangeRefusal}s ({error, code, params}): the head office's codes passed on (FOREIGN_VOUCHER_*,
 * FOREIGN_VOUCHERS_OFF), and this store's {@value #HEAD_OFFICE_OFFLINE} (no answer, another store's voucher) and
 * {@value #HEAD_OFFICE_REFUSED} (a refusal without a code).
 */
@Service
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Log4j2
public class NetworkVouchers {

	public static final String HEAD_OFFICE_OFFLINE = "FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE";
	public static final String HEAD_OFFICE_REFUSED = "FOREIGN_VOUCHER_HEAD_OFFICE_REFUSED";

	/** 3.7.0, part 3h: the gestures of FOREIGN_VOUCHER_REFUSED. */
	static final String CHECK = "Vérification du bon";
	static final String SALE = "Vente";

	/** The head office's answers that refuse the store's own voucher too; any other refusal is lenient (3e). */
	static final List<String> REFUSING_OWN = Arrays.asList("FOREIGN_VOUCHER_AMBIGUOUS", "FOREIGN_VOUCHER_USED_UP",
			"FOREIGN_VOUCHER_OVER", "FOREIGN_VOUCHER_EXPIRED", "FOREIGN_VOUCHER_USE_CONFIRMED", "FOREIGN_VOUCHER_INVALID");

	@Autowired
	private ForeignVouchers foreignVouchers;

	@Autowired
	private HeadOfficeClient headOfficeClient;

	@Autowired
	private ReturnVoucherRepository returnVoucherRepository;

	@Autowired
	private ReturnVoucherService returnVoucherService;

	@Autowired(required = false)
	private TillEvents tillEvents;

	/** The switch, as saved from the last heartbeat. */
	public boolean on() {
		return foreignVouchers.on();
	}

	/**
	 * A voucher number that is not this store's while the store takes part: the head office's voucher (the sale's local
	 * checks are skipped, the hold at the end checks it). Switch off or a blank number: false, nothing read.
	 */
	public boolean foreign(String voucherNumber) {
		return voucherNumber != null && !voucherNumber.trim().isEmpty() && on()
				&& !returnVoucherRepository.findByVoucherNumber(voucherNumber).isPresent();
	}

	// ─── The payment page's question (GET /return-voucher/validate) ─

	/**
	 * The answer of the validate endpoint while the store takes part, in its shape of before ({@code voucher},
	 * {@code isValid}, {@code remainingAmount}) with {@code storeCode}, {@code storeName}, {@code foreign} and
	 * {@code headOfficeChecked}. Another store's voucher: the head office's rest, its refusal as an ExchangeRefusal. The
	 * store's own: the local answer, its rest lowered to the head office's when that is less; refused when the head
	 * office refuses it (ambiguous, used up...); the head office not answering or without it: the local answer.
	 */
	public Map<String, Object> validate(String voucherNumber) {
		String number = voucherNumber == null ? "" : voucherNumber.trim();
		ReturnVoucher local = returnVoucherRepository.findByVoucherNumber(number).orElse(null);
		Map<String, Object> response = new HashMap<>();
		if (local == null) {
			LiveAnswer<ForeignVoucherDTO> answer = headOfficeClient.foreignVoucher(number);
			try {
				refuseUnlessOk(answer, number);
			} catch (ExchangeRefusal refused) {
				throw noted(refused, number, CHECK, null); // 3.7.0, part 3h
			}
			ForeignVoucherDTO voucher = answer.getBody();
			response.put("voucher", voucher);
			response.put("isValid", true);
			response.put("remainingAmount", Quantities.roundAmount(voucher.getRest() == null ? 0.0 : voucher.getRest()));
			response.put("storeCode", voucher.getStoreCode());
			response.put("storeName", voucher.getStoreName());
			response.put("foreign", true);
			response.put("headOfficeChecked", true);
			return response;
		}
		boolean valid = returnVoucherService.isVoucherValid(local);
		double rest = returnVoucherService.getRemainingAmount(local);
		response.put("voucher", local);
		response.put("isValid", valid);
		response.put("remainingAmount", rest);
		response.put("foreign", false);
		response.put("headOfficeChecked", false);
		if (!valid) {
			return response; // refused here already: the head office is not asked
		}
		LiveAnswer<ForeignVoucherDTO> answer = headOfficeClient.foreignVoucher(number);
		if (answer.isOk()) {
			ForeignVoucherDTO voucher = answer.getBody();
			double headOfficeRest = Quantities.roundAmount(voucher.getRest() == null ? 0.0 : voucher.getRest());
			response.put("remainingAmount", Math.min(rest, headOfficeRest));
			response.put("storeCode", voucher.getStoreCode());
			response.put("storeName", voucher.getStoreName());
			response.put("headOfficeChecked", true);
		} else if (answer.isAnswered() && REFUSING_OWN.contains(answer.getCode())) {
			throw noted(refusal(answer), number, CHECK, null);
		}
		return response;
	}

	// ─── The hold, last step of the sale ────────────────────────────

	/**
	 * The sale's voucher payments held at the head office, the last step of the sale method: another store's voucher
	 * held or the sale refused; the store's own held, or refused by the head office (ambiguous, above its rest...), or
	 * taken leniently (VOUCHER_NOT_CHECKED). {@code exchangeCreditNumber}: the exchange's own credit voucher, never sent.
	 * Switch off, or no voucher payment: nothing read, no call. Every hold tried is released if the transaction rolls
	 * back.
	 */
	public void holdForSale(SalesHeader sale, List<Payment> payments, String exchangeCreditNumber) {
		if (sale == null || payments == null || !on()) {
			return;
		}
		Map<String, List<Payment>> byVoucher = new LinkedHashMap<>();
		for (Payment payment : payments) {
			String number = payment.getPaymentReference() == null ? null : payment.getPaymentReference().trim();
			if (payment.getPaymentMethod() == null || payment.getPaymentMethod().getType() != PaymentMethodType.RETURN_VOUCHER
					|| number == null || number.isEmpty()
					|| (exchangeCreditNumber != null && number.equals(exchangeCreditNumber.trim()))) {
				continue;
			}
			byVoucher.computeIfAbsent(number, key -> new ArrayList<>()).add(payment);
		}
		if (byVoucher.isEmpty()) {
			return;
		}
		String salesNumber = sale.getSalesNumber();
		List<String> tried = new ArrayList<>();
		releaseOnRollback(salesNumber, tried);
		for (Map.Entry<String, List<Payment>> entry : byVoucher.entrySet()) {
			String number = entry.getKey();
			double amount = 0.0;
			for (Payment payment : entry.getValue()) {
				amount += Quantities.roundAmount(payment.getTotalAmount() == null ? 0.0 : payment.getTotalAmount());
			}
			amount = Quantities.roundAmount(amount);
			ReturnVoucher own = returnVoucherRepository.findByVoucherNumber(number).orElse(null);
			tried.add(number);
			LiveAnswer<ForeignVoucherDTO> answer = headOfficeClient.holdVoucher(number, salesNumber, amount);
			if (own == null) { // 3d: another store's voucher
				try {
					refuseUnlessOk(answer, number);
				} catch (ExchangeRefusal refused) {
					throw noted(refused, number, SALE, amount); // 3.7.0, part 3h
				}
				stamp(entry.getValue(), answer.getBody().getStoreCode());
				held(sale, number, answer.getBody()); // 3.7.0, part 3g: the rest for the "reste" slip
				if (tillEvents != null) { // 3.7.0, part 3h
					tillEvents.foreignVoucherUsed(sale, number, answer.getBody().getStoreCode(), amount,
							answer.getBody().getRest());
				}
				log.info("Vouchers: {} of voucher '{}' of store '{}' held at the head office for sale '{}'", amount, number,
						answer.getBody().getStoreCode(), salesNumber);
				continue;
			}
			// 3e: this store's own voucher (debited here already, by the payments)
			if (answer.isOk()) {
				stamp(entry.getValue(), answer.getBody().getStoreCode());
				held(sale, number, answer.getBody()); // 3.7.0, part 3g
				double checked = own.getCheckedUsedAmount() == null ? 0.0 : own.getCheckedUsedAmount();
				own.setCheckedUsedAmount(Quantities.roundAmount(checked + amount));
				returnVoucherRepository.save(own);
				continue;
			}
			if (answer.isAnswered() && REFUSING_OWN.contains(answer.getCode())) {
				throw noted(refusal(answer), number, SALE, amount);
			}
			String reason = !answer.isAnswered() ? answer.getMessage()
					: answer.getCode() != null ? answer.getCode() : "refused (" + answer.getStatus() + ")";
			log.warn("Vouchers: own voucher '{}' taken for sale '{}' without the head office's check ({})", number,
					salesNumber, reason);
			if (tillEvents != null) {
				tillEvents.voucherNotChecked(sale, number, amount, reason);
			}
		}
	}

	/** 3.7.0, part 3g: the head office's answer to a hold kept on the sale (its rest after it), for the sale's answer. */
	private static void held(SalesHeader sale, String number, ForeignVoucherDTO answer) {
		if (sale.getHeldVouchers() == null) {
			sale.setHeldVouchers(new LinkedHashMap<>());
		}
		sale.getHeldVouchers().put(number, answer);
	}

	/** 3.7.0, part 3h: the refusal written in the event log (FOREIGN_VOUCHER_REFUSED), then thrown by the caller. */
	private ExchangeRefusal noted(ExchangeRefusal refused, String number, String gesture, Double amount) {
		if (tillEvents != null) {
			tillEvents.foreignVoucherRefused(number, refused, gesture, amount);
		}
		return refused;
	}

	private static void stamp(List<Payment> payments, String storeCode) {
		for (Payment payment : payments) {
			payment.setVoucherStoreCode(storeCode);
		}
	}

	/** After a rollback, each hold tried released (the list is read then: the holds tried until the failure). */
	private void releaseOnRollback(String salesNumber, List<String> tried) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				if (status != STATUS_COMMITTED) {
					release(salesNumber, tried);
				}
			}
		});
	}

	/** Best effort: each voucher's hold of the sale given back; never throws. */
	void release(String salesNumber, List<String> tried) {
		for (String number : tried) {
			try {
				LiveAnswer<ForeignVoucherDTO> answer = headOfficeClient.releaseVoucher(number, salesNumber);
				if (answer.isOk()) {
					log.info("Vouchers: the hold of voucher '{}' for sale '{}' released (rollback)", number, salesNumber);
				} else {
					log.warn("Vouchers: the hold of voucher '{}' for sale '{}' not released ({}); the head office lists it",
							number, salesNumber, answer.isAnswered() ? answer.getCode() : answer.getMessage());
				}
			} catch (RuntimeException e) {
				log.warn("Vouchers: the hold of voucher '{}' for sale '{}' not released ({})", number, salesNumber,
						e.toString());
			}
		}
	}

	/** Not a 200 with a body: the refusal with its code; no answer: {@value #HEAD_OFFICE_OFFLINE}. */
	static void refuseUnlessOk(LiveAnswer<?> answer, String voucherNumber) {
		if (answer.isOk()) {
			return;
		}
		if (!answer.isAnswered()) {
			throw new ExchangeRefusal(409, HEAD_OFFICE_OFFLINE, "The head office does not answer (" + answer.getMessage()
					+ "): a voucher of another store cannot be taken now", "voucherNumber", voucherNumber);
		}
		throw refusal(answer);
	}

	private static ExchangeRefusal refusal(LiveAnswer<?> answer) {
		if (answer.getCode() == null) {
			return new ExchangeRefusal(409, HEAD_OFFICE_REFUSED,
					answer.getError() == null ? "The head office refused (" + answer.getStatus() + ")" : answer.getError(),
					"status", answer.getStatus());
		}
		return new ExchangeRefusal(answer.getStatus() == 400 ? 400 : 409, answer.getCode(), answer.getError(),
				answer.getParams());
	}
}
