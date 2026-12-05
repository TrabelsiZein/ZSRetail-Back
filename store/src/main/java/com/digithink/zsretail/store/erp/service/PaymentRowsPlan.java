package com.digithink.zsretail.store.erp.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.store.erp.model.PaymentHeader;
import com.digithink.zsretail.store.erp.model.PaymentLine;

/**
 * 3.6.0 test round of 2026-12-05 (the payment method change took 16 s on a session of 148 sales): the ERP payment
 * export rows of a session computed in memory, in one pass over its sales, exactly as
 * {@link SessionExportService#rebuildSessionPaymentRows(com.digithink.zsretail.core.model.CashierSession, SalesHeader)}
 * makes them sale by sale through the database (the same rules, in the same order, so the same amounts to the last
 * bit):
 * <ul>
 * <li>one header per payment class (the method's code) of the methods sent to the ERP, its post date the first
 * payment's date, moved to a later one when a later sale brings it;</li>
 * <li>a method of type CLIENT_ESPECES: one line per customer, the session's total for him (each sale's cash less its
 * change, the whole cash when the change is not less), its payment the first one, its ticket the last sale's, every
 * payment linked;</li>
 * <li>any other method: one line per payment (a sale without a customer has none), with its title number, due date
 * and drawer.</li>
 * </ul>
 * {@link #same} says whether the rows of a class in the database are these rows (ids aside), so that only a class
 * that differs is written again.
 */
final class PaymentRowsPlan {

	/** A header to be: its class, its post date, its lines in their order of creation. */
	static final class Header {
		final String paymentClass;
		LocalDate postDate;
		final List<Line> lines = new ArrayList<>();

		Header(String paymentClass, LocalDate postDate) {
			this.paymentClass = paymentClass;
			this.postDate = postDate;
		}
	}

	/** A line to be, with the fields of {@link PaymentLine}. */
	static final class Line {
		String custNo;
		Double amount;
		String fenceNo;
		String ticketNo;
		String titleNumber;
		LocalDate dueDate;
		String drawerName;
		Payment payment;
		final List<Payment> payments = new ArrayList<>();
	}

	private PaymentRowsPlan() {
	}

	/**
	 * The rows of a session: its sales in the order given (the full rebuild's order), each with its payments (in their
	 * order, by id).
	 * @param sessionNumber the lines' fence number
	 * @return the headers by class, in their order of creation
	 */
	static Map<String, Header> of(List<SalesHeader> sales, Map<Long, List<Payment>> paymentsBySale,
			String sessionNumber) {
		Map<String, Header> headers = new LinkedHashMap<>();
		for (SalesHeader sale : sales) {
			List<Payment> salePayments = paymentsBySale.getOrDefault(sale.getId(), Collections.emptyList());
			if (salePayments.isEmpty() || sale.getCashierSession() == null) {
				continue;
			}
			List<Payment> sent = salePayments.stream().filter(p -> SessionExportService.sentToErp(p.getPaymentMethod()))
					.collect(Collectors.toList());
			if (sent.isEmpty()) {
				continue;
			}
			Map<String, List<Payment>> byClass = sent.stream()
					.collect(Collectors.groupingBy(p -> p.getPaymentMethod().getCode()));
			for (Map.Entry<String, List<Payment>> entry : byClass.entrySet()) {
				addSale(headers, entry.getKey(), entry.getValue(), sale, sessionNumber);
			}
		}
		return headers;
	}

	/** One sale's payments of one class, as SessionExportService.createPaymentHeadersAndLines adds them. */
	private static void addSale(Map<String, Header> headers, String paymentClass, List<Payment> group, SalesHeader sale,
			String sessionNumber) {
		LocalDate postDate = group.get(0).getPaymentDate().toLocalDate();
		Header header = headers.get(paymentClass);
		if (header == null) {
			header = new Header(paymentClass, postDate);
			headers.put(paymentClass, header);
		} else if (postDate.isAfter(header.postDate)) {
			header.postDate = postDate;
		}
		List<Long> existingPaymentIds = header.lines.stream().filter(line -> line.payment != null)
				.map(line -> line.payment.getId()).collect(Collectors.toList());

		if (group.get(0).getPaymentMethod().getType() == PaymentMethodType.CLIENT_ESPECES) {
			Map<String, List<Payment>> byCustomer = group.stream()
					.filter(p -> !existingPaymentIds.contains(p.getId()))
					.filter(p -> p.getSalesHeader().getCustomer() != null)
					.collect(Collectors.groupingBy(p -> p.getSalesHeader().getCustomer().getCustomerCode()));
			for (Map.Entry<String, List<Payment>> entry : byCustomer.entrySet()) {
				String custNo = entry.getKey();
				List<Payment> custPayments = entry.getValue();
				double newAmount = custPayments.stream()
						.mapToDouble(p -> p.getTotalAmount() != null ? p.getTotalAmount() : 0.0).sum();
				double change = sale.getChangeAmount() != null ? sale.getChangeAmount() : 0.0;
				double adjustedAmount = (newAmount - change) > 0 ? (newAmount - change) : newAmount;
				Line existing = header.lines.stream().filter(line -> custNo.equals(line.custNo)).findFirst()
						.orElse(null);
				if (existing == null) {
					Line line = new Line();
					line.payment = custPayments.get(0);
					line.custNo = custNo;
					line.amount = adjustedAmount;
					line.fenceNo = sessionNumber;
					line.ticketNo = custPayments.get(0).getSalesHeader().getSalesNumber();
					line.payments.addAll(custPayments);
					header.lines.add(line);
				} else {
					existing.amount = existing.amount + adjustedAmount;
					existing.ticketNo = custPayments.get(custPayments.size() - 1).getSalesHeader().getSalesNumber();
					List<Long> alreadyLinked = existing.payments.stream().map(Payment::getId).collect(Collectors.toList());
					custPayments.stream().filter(p -> !alreadyLinked.contains(p.getId())).forEach(existing.payments::add);
				}
			}
		} else {
			for (Payment payment : group) {
				if (existingPaymentIds.contains(payment.getId())) {
					continue;
				}
				SalesHeader ticket = payment.getSalesHeader();
				String custNo = ticket.getCustomer() != null ? ticket.getCustomer().getCustomerCode() : null;
				if (custNo == null) {
					continue;
				}
				Line line = new Line();
				line.payment = payment;
				line.custNo = custNo;
				line.amount = payment.getTotalAmount() != null ? payment.getTotalAmount() : 0.0;
				line.fenceNo = sessionNumber;
				line.ticketNo = ticket.getSalesNumber();
				line.titleNumber = payment.getTitleNumber();
				line.dueDate = payment.getDueDate();
				line.drawerName = payment.getDrawerName();
				header.lines.add(line);
			}
		}
	}

	/**
	 * The rows of a class in the database are the planned ones (ids aside): one header, not synchronised, no ERP
	 * number, the same post date, and the same lines (each field, its payment, the payments linked), in any order.
	 */
	static boolean same(List<PaymentHeader> existing, Map<PaymentHeader, List<PaymentLine>> linesOf, Header planned) {
		if (planned == null || existing.size() != 1) {
			return false;
		}
		PaymentHeader header = existing.get(0);
		if (header.getSynchronizationStatus() != SynchronizationStatus.NOT_SYNCHED || header.getErpNo() != null
				|| !Objects.equals(header.getPostDate(), planned.postDate)) {
			return false;
		}
		List<String> rows = linesOf.getOrDefault(header, Collections.emptyList()).stream().map(PaymentRowsPlan::key)
				.sorted().collect(Collectors.toList());
		List<String> plannedRows = planned.lines.stream().map(PaymentRowsPlan::key).sorted()
				.collect(Collectors.toList());
		return rows.equals(plannedRows);
	}

	/** A line of the database, as a comparable text (ids of its payments, not the line's own). */
	static String key(PaymentLine line) {
		return key(line.getCustNo(), line.getAmount(), line.getFenceNo(), line.getTicketNo(), line.getTitleNumber(),
				line.getDueDate(), line.getDrawerName(), line.getSynched(), line.getPayment(), line.getPayments());
	}

	private static String key(Line line) {
		return key(line.custNo, line.amount, line.fenceNo, line.ticketNo, line.titleNumber, line.dueDate,
				line.drawerName, Boolean.FALSE, line.payment, line.payments);
	}

	private static String key(String custNo, Double amount, String fenceNo, String ticketNo, String titleNumber,
			LocalDate dueDate, String drawerName, Boolean synched, Payment payment, List<Payment> payments) {
		List<Long> linked = payments == null ? Collections.emptyList()
				: payments.stream().map(Payment::getId).sorted().collect(Collectors.toList());
		return String.join("|", String.valueOf(custNo), String.valueOf(amount), String.valueOf(fenceNo),
				String.valueOf(ticketNo), String.valueOf(titleNumber), String.valueOf(dueDate),
				String.valueOf(drawerName), String.valueOf(Boolean.TRUE.equals(synched)),
				String.valueOf(payment == null ? null : payment.getId()), linked.toString());
	}

	/** The entities of a planned header and its lines, ready to be saved (the header first). */
	static PaymentHeader newHeader(Header planned, com.digithink.zsretail.core.model.CashierSession session) {
		PaymentHeader header = new PaymentHeader();
		header.setCashierSession(session);
		header.setPaymentClass(planned.paymentClass);
		header.setPostDate(planned.postDate);
		header.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		return header;
	}

	static PaymentLine newLine(Line planned, PaymentHeader header) {
		PaymentLine line = new PaymentLine();
		line.setPaymentHeader(header);
		line.setPayment(planned.payment);
		line.setCustNo(planned.custNo);
		line.setAmount(planned.amount);
		line.setFenceNo(planned.fenceNo);
		line.setTicketNo(planned.ticketNo);
		line.setTitleNumber(planned.titleNumber);
		line.setDueDate(planned.dueDate);
		line.setDrawerName(planned.drawerName);
		line.setSynched(false);
		line.setPayments(new ArrayList<>(planned.payments));
		return line;
	}
}
