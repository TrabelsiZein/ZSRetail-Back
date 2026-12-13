package com.digithink.zsretail.store.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.link.dto.ForeignVoucherDTO;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;

/**
 * 3.7.0, exchange step 3, part 3g (docs/roadmap/exchange.md "Part 3g"): the vouchers a ticket was paid with, for the
 * till's prints: the payment row names the voucher's store when it is another store's, and after a partial use a
 * "reste" slip is printed (same number, the voucher's store, what is left), for the store's own vouchers too, on every
 * store (switch on or off). One entry per voucher, in payment order: {@code voucherNumber}, {@code amount} (paid with it
 * on this ticket), {@code storeCode}, {@code storeName} (known from the head office's answer only), {@code foreign};
 * with the rests (the sale's answer, not the reprint): {@code rest}, {@code voucherAmount}, {@code expiryDate}. The rest
 * of the store's own voucher is its local balance after the sale, the head office's when that is less; another store's
 * is the head office's answer to the hold. The exchange's own credit voucher is not listed (the exchange prints its own
 * rest). A ticket without a voucher payment: an empty list, and the answers stay as before (no key).
 */
@Service
public class SaleVouchers {

	/** The store's code (the head office knows the store by it; the coded voucher numbers carry it). */
	static final String STORE_CODE_SETTING = "DEFAULT_LOCATION";

	private final ReturnVoucherRepository vouchers;
	private final ReturnVoucherService voucherService;
	private final GeneralSetupService generalSetup;

	public SaleVouchers(ReturnVoucherRepository vouchers, ReturnVoucherService voucherService,
			GeneralSetupService generalSetup) {
		this.vouchers = vouchers;
		this.voucherService = voucherService;
		this.generalSetup = generalSetup;
	}

	/** The ticket's vouchers; {@code withRests}: the rests after it too (the sale's answer). */
	public List<Map<String, Object>> of(SalesHeader sale, List<Payment> payments, boolean withRests) {
		Map<String, Map<String, Object>> byNumber = new LinkedHashMap<>();
		for (Payment payment : payments == null ? Collections.<Payment>emptyList() : payments) {
			if (payment.getPaymentMethod() == null || payment.getPaymentMethod().getType() != PaymentMethodType.RETURN_VOUCHER
					|| Boolean.TRUE.equals(payment.getExchangeCredit()) || blank(payment.getPaymentReference())) {
				continue;
			}
			String number = payment.getPaymentReference().trim();
			Map<String, Object> entry = byNumber.computeIfAbsent(number, key -> {
				Map<String, Object> made = new LinkedHashMap<>();
				made.put("voucherNumber", key);
				made.put("amount", 0.0);
				return made;
			});
			double paid = payment.getTotalAmount() == null ? 0.0 : payment.getTotalAmount();
			entry.put("amount", Quantities.roundAmount((Double) entry.get("amount") + paid));
			if (!blank(payment.getVoucherStoreCode())) {
				entry.put("storeCode", payment.getVoucherStoreCode().trim());
			}
		}
		if (byNumber.isEmpty()) {
			return Collections.emptyList();
		}
		Map<String, ForeignVoucherDTO> held = sale == null || sale.getHeldVouchers() == null ? Collections.emptyMap()
				: sale.getHeldVouchers();
		String own = null;
		List<Map<String, Object>> result = new ArrayList<>();
		for (Map<String, Object> entry : byNumber.values()) {
			String number = (String) entry.get("voucherNumber");
			ReturnVoucher local = vouchers.findByVoucherNumber(number).orElse(null);
			ForeignVoucherDTO answer = held.get(number);
			if (entry.get("storeCode") == null) {
				if (answer != null && !blank(answer.getStoreCode())) {
					entry.put("storeCode", answer.getStoreCode());
				} else if (local != null) {
					own = own != null ? own : ownCode();
					entry.put("storeCode", own);
				}
			}
			entry.put("storeName", answer == null ? null : answer.getStoreName());
			entry.put("foreign", local == null);
			if (withRests) {
				Double rest = local == null ? null : voucherService.getRemainingAmount(local);
				if (answer != null && answer.getRest() != null) {
					rest = rest == null ? answer.getRest() : Math.min(rest, answer.getRest());
				}
				entry.put("rest", rest == null ? null : Quantities.roundAmount(Math.max(0.0, rest)));
				entry.put("voucherAmount", local != null ? local.getVoucherAmount() : answer == null ? null : answer.getAmount());
				LocalDate expiry = local != null ? local.getExpiryDate() : answer == null ? null : answer.getExpiryDate();
				entry.put("expiryDate", expiry);
			}
			result.add(entry);
		}
		return result;
	}

	/** {@code vouchers} put in a ticket's answer when it was paid with one; nothing otherwise (the answer as before). */
	public void put(Map<String, Object> answer, SalesHeader sale, List<Payment> payments, boolean withRests) {
		List<Map<String, Object>> list = of(sale, payments, withRests);
		if (!list.isEmpty()) {
			answer.put("vouchers", list);
		}
	}

	private String ownCode() {
		String code = generalSetup.findValueByCode(STORE_CODE_SETTING);
		return blank(code) ? null : code.trim();
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}
}
