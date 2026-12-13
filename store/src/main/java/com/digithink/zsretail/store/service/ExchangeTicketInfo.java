package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;

/**
 * 3.7.0, exchange part 1d (docs/roadmap/exchange.md): what the receipt of an exchange's new ticket prints in its block
 * "Articles retournés", in its answers (process-sale's shape: POST /exchange, the receipt, the history's detail and
 * reprint): {@code exchange = { originalTicketNumber, returnNumber, returnId, credit, creditUsed, lines: [{ itemCode,
 * name, variantDescription, quantity, amount }], restMode NONE | KEPT_AS_VOUCHER | FORFEITED, voucherNumber, rest,
 * forfeitedAmount }}. A ticket that is not an exchange's gets nothing, and no query (its answer as before).
 */
@Component
public class ExchangeTicketInfo {

	@Autowired
	private ReturnHeaderRepository returnHeaderRepository;

	@Autowired
	private ReturnLineRepository returnLineRepository;

	@Autowired
	private PaymentRepository paymentRepository;

	/** Puts {@code exchange} into the answer when the ticket is an exchange's; else nothing. */
	public void put(Map<String, Object> answer, SalesHeader ticket) {
		Map<String, Object> info = of(ticket);
		if (info != null) {
			answer.put("exchange", info);
		}
	}

	/**
	 * The Tickets history's mark (part 1d): {@code exchangeReturnId} and {@code exchangeReturnNumber} on an exchange's
	 * new ticket (one query for it), nothing on any other ticket.
	 */
	public void putLink(Map<String, Object> row, SalesHeader ticket) {
		if (ticket == null || ticket.getExchangeReturnId() == null) {
			return;
		}
		row.put("exchangeReturnId", ticket.getExchangeReturnId());
		row.put("exchangeReturnNumber", returnHeaderRepository.findById(ticket.getExchangeReturnId())
				.map(ReturnHeader::getReturnNumber).orElse(null));
	}

	/** The block's data, or null for a ticket that is not an exchange's (or whose return is gone). */
	public Map<String, Object> of(SalesHeader ticket) {
		if (ticket == null || ticket.getExchangeReturnId() == null) {
			return null;
		}
		ReturnHeader returned = returnHeaderRepository.findById(ticket.getExchangeReturnId()).orElse(null);
		if (returned == null) {
			return null;
		}
		double creditUsed = 0;
		for (Payment payment : paymentRepository.findBySalesHeader(ticket)) {
			if (Boolean.TRUE.equals(payment.getExchangeCredit()) && payment.getTotalAmount() != null) {
				creditUsed += payment.getTotalAmount();
			}
		}
		return info(returned, returnLineRepository.findByReturnHeader(returned), round(creditUsed));
	}

	/** The block's data from the return, its lines and the credit the ticket used. */
	static Map<String, Object> info(ReturnHeader returned, List<ReturnLine> returnLines, double creditUsed) {
		double credit = round(returned.getTotalReturnAmount() == null ? 0 : returned.getTotalReturnAmount());
		Map<String, Object> info = new LinkedHashMap<>();
		info.put("originalTicketNumber", returned.originalTicketNumber()); // 3.7.0, exchange 2c: or the snapshot's
		if (returned.foreignOriginal()) { // 3.7.0, exchange 2c: the store of a ticket of another store
			info.put("originalStoreCode", returned.getOriginalStoreCode());
			info.put("originalStoreName", returned.getOriginalStoreName());
		}
		info.put("returnNumber", returned.getReturnNumber());
		info.put("returnId", returned.getId());
		info.put("credit", credit);
		info.put("creditUsed", creditUsed);
		List<Map<String, Object>> lines = new ArrayList<>();
		for (ReturnLine line : returnLines) {
			Item item = line.getItem();
			Map<String, Object> shown = new LinkedHashMap<>();
			shown.put("itemCode", item == null ? null : item.getItemCode());
			shown.put("name", item == null ? null : item.getName());
			shown.put("variantDescription", item == null ? null : item.getVariantDescription());
			shown.put("quantity", line.getQuantity() == null ? BigDecimal.ZERO : line.getQuantity());
			shown.put("amount", line.getLineTotalIncludingVat() == null ? null : round(line.getLineTotalIncludingVat()));
			lines.add(shown);
		}
		info.put("lines", lines);
		ReturnVoucher voucher = returned.getReturnVoucher();
		double forfeited = voucher == null || voucher.getForfeitedAmount() == null ? 0 : round(voucher.getForfeitedAmount());
		double rest = round(Math.max(0, credit - creditUsed));
		String restMode = "NONE";
		if (forfeited > 0.0005) {
			restMode = "FORFEITED";
		} else if (rest > 0.0005) {
			restMode = "KEPT_AS_VOUCHER";
		}
		info.put("restMode", restMode);
		info.put("voucherNumber", voucher == null ? null : voucher.getVoucherNumber());
		info.put("rest", rest);
		info.put("forfeitedAmount", forfeited);
		return info;
	}

	private static double round(double value) {
		return Math.round(value * 1000.0) / 1000.0;
	}
}
