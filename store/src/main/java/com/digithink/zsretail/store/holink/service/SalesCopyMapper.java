package com.digithink.zsretail.store.holink.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.digithink.zsretail.core.link.dto.PaymentCopyDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.ReturnLineCopyDTO;
import com.digithink.zsretail.core.link.dto.SessionCopyDTO;
import com.digithink.zsretail.core.link.dto.SessionCountCopyDTO;
import com.digithink.zsretail.core.link.dto.SessionScannedCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketLineCopyDTO;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.store.model.SessionCashCount;
import com.digithink.zsretail.store.service.ScannedTicketsSummary;

/**
 * Builds the copies sent to the head office (task 2.2) from the store's entities. Pure mapping, no database access:
 * the caller loads the header and its lines. Every reference becomes a business code plus a readable name; no
 * database id is copied. Lines keep the store's order (by id) and are numbered from 1.
 */
public final class SalesCopyMapper {

	private static final Comparator<_BaseEntity> STORE_ORDER = Comparator.comparing(_BaseEntity::getId,
			Comparator.nullsLast(Comparator.naturalOrder()));

	private SalesCopyMapper() {
	}

	/**
	 * 3.6.0, conventions step 6, U1: the codes of a ticket's convention card (sales_header.convention_id and
	 * convention_card_id, read by the caller): the copies carry them, never the ids.
	 */
	public static final class CardNames {

		public final String conventionCode;
		public final String cardNumber;
		/**
		 * 3.6.0, conventions step 5, B2: the document's Relevé figures (store.service.ConventionFigures, read by the
		 * caller): a ticket's as sold, a return's what it took back; null: none sent (no benefit, nothing counted taken
		 * back).
		 */
		public final BigDecimal publicAmount;
		public final BigDecimal paidAmount;

		public CardNames(String conventionCode, String cardNumber) {
			this(conventionCode, cardNumber, null, null);
		}

		public CardNames(String conventionCode, String cardNumber, BigDecimal publicAmount, BigDecimal paidAmount) {
			this.conventionCode = conventionCode;
			this.cardNumber = cardNumber;
			this.publicAmount = publicAmount;
			this.paidAmount = paidAmount;
		}

		/** The same names with the document's figures (both null: none). */
		public CardNames withFigures(BigDecimal publicAmount, BigDecimal paidAmount) {
			return new CardNames(conventionCode, cardNumber, publicAmount, paidAmount);
		}
	}

	/** A ticket without its card's names (a ticket without a card). */
	public static TicketCopyDTO ticket(SalesHeader header, List<SalesLine> lines, List<Payment> payments) {
		return ticket(header, lines, payments, null);
	}

	/**
	 * U1: with the names of the ticket's convention card (null: the ticket has none). A ticket with a card carries them,
	 * its use and the sum of its lines' amounts; each counted line its amount. Without a card nothing is added: the
	 * same JSON as before.
	 */
	public static TicketCopyDTO ticket(SalesHeader header, List<SalesLine> lines, List<Payment> payments,
			CardNames card) {
		TicketCopyDTO copy = new TicketCopyDTO();
		copy.setSalesNumber(header.getSalesNumber());
		copy.setSalesDate(header.getSalesDate());
		copy.setCompletedDate(header.getCompletedDate());
		copy.setStatus(name(header.getStatus()));
		copy.setSubtotal(header.getSubtotal());
		copy.setTaxAmount(header.getTaxAmount());
		copy.setDiscountAmount(header.getDiscountAmount());
		copy.setDiscountPercentage(header.getDiscountPercentage());
		copy.setTotalAmount(header.getTotalAmount());
		copy.setPaidAmount(header.getPaidAmount());
		copy.setChangeAmount(header.getChangeAmount());
		copy.setDiscountSource(header.getDiscountSource());
		Promotion promotion = header.getPromotion();
		if (promotion != null) {
			copy.setPromotionCode(promotion.getCode());
			copy.setPromotionName(promotion.getName());
		}
		Customer customer = header.getCustomer();
		if (customer != null) {
			copy.setCustomerCode(customer.getCustomerCode());
			copy.setCustomerName(customer.getName());
		}
		UserAccount cashier = header.getCreatedByUser();
		if (cashier != null) {
			copy.setCashierLogin(cashier.getUsername());
			copy.setCashierName(cashier.getFullName());
		}
		copy.setSessionNumber(sessionNumber(header.getCashierSession()));
		LoyaltyMember member = header.getLoyaltyMember();
		if (member != null) {
			copy.setLoyaltyCardNumber(member.getCardNumber());
			copy.setLoyaltyMemberName(fullName(member.getFirstName(), member.getLastName()));
		}
		copy.setLoyaltyPointsEarned(header.getLoyaltyPointsEarned());
		copy.setLoyaltyPointsRedeemed(header.getLoyaltyPointsRedeemed());
		copy.setLoyaltyDeductionAmount(header.getLoyaltyDeductionAmount());
		copy.setLoyaltyEarnBase(header.getLoyaltyEarnBase()); // 3.7.0, exchange 2e: absent when null
		copy.setInvoiced(header.getInvoiced());
		copy.setInvoiceNumber(header.getInvoiceNumber());
		copy.setTableNumber(header.getTableNumber());
		copy.setNotes(header.getNotes());

		int lineNo = 0;
		for (SalesLine line : inStoreOrder(lines)) {
			TicketLineCopyDTO lineCopy = new TicketLineCopyDTO();
			lineCopy.setLineNo(++lineNo);
			Item item = line.getItem();
			if (item != null) {
				lineCopy.setItemCode(item.getItemCode());
				lineCopy.setItemName(item.getName());
			}
			lineCopy.setQuantity(line.getQuantity()); // 2.2.1: normalized, 2 stays 2 (the copy hash of 2.2.0), 0.2 travels
			lineCopy.setUnitPrice(line.getUnitPrice());
			lineCopy.setUnitPriceIncludingVat(line.getUnitPriceIncludingVat());
			lineCopy.setVatPercent(line.getVatPercent());
			lineCopy.setVatAmount(line.getVatAmount());
			lineCopy.setDiscountPercentage(line.getDiscountPercentage());
			lineCopy.setDiscountAmount(line.getDiscountAmount());
			lineCopy.setDiscountSource(line.getDiscountSource());
			lineCopy.setPromotionCode(line.getPromotion() == null ? null : line.getPromotion().getCode());
			lineCopy.setPromotionName(line.getPromotion() == null ? null : line.getPromotion().getName()); // 3.13.0
			lineCopy.setLineTotal(line.getLineTotal());
			lineCopy.setLineTotalIncludingVat(line.getLineTotalIncludingVat());
			lineCopy.setConventionAmount(line.getConventionAmount());
			// 3.7.0, sellers B6: the seller's code and name, as filled by SellerNames (null without a seller)
			lineCopy.setSellerCode(line.getSellerCode());
			lineCopy.setSellerName(line.getSellerName());
			// 3.7.0, exchange 2e: false on a line that earned no points (rules A and B), absent otherwise
			lineCopy.setLoyaltyEligible(Boolean.FALSE.equals(line.getLoyaltyEligible()) ? Boolean.FALSE : null);
			lineCopy.setPromotionExtraPercentage(line.getPromotionExtraPercentage()); // 3.11.0: absent when null
			lineCopy.setPromotionExtraAmount(line.getPromotionExtraAmount());
			copy.getLines().add(lineCopy);
		}
		if (card != null) {
			copy.setConventionCode(card.conventionCode);
			copy.setConventionCardNumber(card.cardNumber);
			copy.setConventionUse(header.getConventionUse());
			// Unrounded, as the returns': the store counts round(sum of the lines kept) once, and so must the head office
			// (a line may hold the till's amount as sent, L3: a rounded header could then be a millime off)
			copy.setConventionAmount(sum(copy.getLines().stream().map(TicketLineCopyDTO::getConventionAmount)));
			copy.setConventionPublicAmount(amount(card.publicAmount)); // B2: the Relevé's figures as sold
			copy.setConventionPaidAmount(amount(card.paidAmount));
		}
		for (Payment payment : inStoreOrder(payments)) {
			PaymentCopyDTO paymentCopy = new PaymentCopyDTO();
			PaymentMethod method = payment.getPaymentMethod();
			if (method != null) {
				paymentCopy.setPaymentMethodCode(method.getCode());
				paymentCopy.setPaymentMethodName(method.getName());
			}
			paymentCopy.setAmount(payment.getTotalAmount());
			paymentCopy.setPaymentDate(payment.getPaymentDate());
			paymentCopy.setTitleNumber(payment.getTitleNumber());
			paymentCopy.setDueDate(payment.getDueDate());
			copy.getPayments().add(paymentCopy);
		}
		return copy;
	}

	/** A return without its original ticket's card names (a ticket without a card). */
	public static ReturnCopyDTO returnCopy(ReturnHeader header, List<ReturnLine> lines) {
		return returnCopy(header, lines, null);
	}

	/**
	 * 3.7.0, exchange step 3, part 3f: the voucher of each return voucher payment of a ticket copy, in the copy's payment
	 * order (the ticket's own). A payment checked at the head office (voucher_store_code set) sends its number and that
	 * code whatever the switch now (its hold is confirmed even after the switch is turned off); another voucher payment
	 * sends its number alone while the store takes part ({@code takesPart}), so the head office can release a hold whose
	 * answer the store never had. Every other payment, and every payment of a store that never took part, as before.
	 */
	public static void voucherPayments(TicketCopyDTO copy, List<Payment> payments, boolean takesPart) {
		List<Payment> ordered = inStoreOrder(payments);
		for (int i = 0; i < ordered.size() && i < copy.getPayments().size(); i++) {
			Payment payment = ordered.get(i);
			PaymentCopyDTO paymentCopy = copy.getPayments().get(i);
			String number = payment.getPaymentReference() == null ? "" : payment.getPaymentReference().trim();
			if (number.isEmpty()) {
				continue;
			}
			String storeCode = payment.getVoucherStoreCode() == null ? "" : payment.getVoucherStoreCode().trim();
			if (!storeCode.isEmpty()) {
				paymentCopy.setVoucherNumber(number);
				paymentCopy.setVoucherStoreCode(storeCode);
			} else if (takesPart && payment.getPaymentMethod() != null
					&& payment.getPaymentMethod().getType() == com.digithink.zsretail.core.model.enumeration.PaymentMethodType.RETURN_VOUCHER) {
				paymentCopy.setVoucherNumber(number);
			}
		}
	}

	/**
	 * 3.7.0, exchange 3c: the copy's voucherUsedAmount, what is used of the voucher now (0 when nothing). Called only
	 * while the store takes part in the vouchers between stores (JpaSalesDocumentSource.voucherUse).
	 */
	public static void voucherUse(ReturnCopyDTO copy, ReturnVoucher voucher) {
		copy.setVoucherUsedAmount(uncheckedUsed(voucher));
	}

	/**
	 * 3.7.0, exchange 3d + 3e (decision 1): what is used of the voucher here without a hold at the head office, the used
	 * amount less checkedUsedAmount (never below 0): the uses held there are counted there, from its holds.
	 */
	public static double uncheckedUsed(ReturnVoucher voucher) {
		double used = voucher.getUsedAmount() == null ? 0.0 : voucher.getUsedAmount();
		double checked = voucher.getCheckedUsedAmount() == null ? 0.0 : voucher.getCheckedUsedAmount();
		return Math.max(0.0, com.digithink.zsretail.core.utils.Quantities.roundAmount(used - checked));
	}

	/**
	 * U1: with the names of the original ticket's convention card (null: it has none). Such a return carries them, the
	 * original ticket's completed date and the amount it gives back: each line the share of its original line's
	 * amount (that amount times the quantity returned over the quantity sold, unrounded, as ConventionUsage counts it),
	 * the header their sum. Without a card nothing is added: the same JSON as before.
	 */
	public static ReturnCopyDTO returnCopy(ReturnHeader header, List<ReturnLine> lines, CardNames card) {
		return returnCopy(header, lines, card, null);
	}

	/**
	 * 3.7.0, exchange step 2, part 2b: with the position of each returned line in its ticket's copy (originalLineNo, the
	 * ticket's copy numbering its lines 1, 2, 3... in the store's order: {@link #linePositions}); positions null (a store
	 * not taking part in the exchanges between stores): none sent, the same JSON as before.
	 */
	public static ReturnCopyDTO returnCopy(ReturnHeader header, List<ReturnLine> lines, CardNames card,
			Map<Long, Integer> positions) {
		ReturnCopyDTO copy = new ReturnCopyDTO();
		copy.setReturnNumber(header.getReturnNumber());
		copy.setReturnDate(header.getReturnDate());
		copy.setStatus(name(header.getStatus()));
		copy.setReturnType(name(header.getReturnType()));
		copy.setOriginalSalesNumber(header.originalTicketNumber()); // 3.7.0, exchange 2c: or the snapshot's
		if (header.foreignOriginal()) { // 3.7.0, exchange 2c: a ticket of another store, its store's code
			copy.setOriginalStoreCode(header.getOriginalStoreCode());
		}
		copy.setTotalReturnAmount(header.getTotalReturnAmount());
		copy.setDiscountPercentage(header.getDiscountPercentage());
		UserAccount cashier = header.getCreatedByUser();
		if (cashier != null) {
			copy.setCashierLogin(cashier.getUsername());
			copy.setCashierName(cashier.getFullName());
		}
		copy.setSessionNumber(sessionNumber(header.getCashierSession()));
		ReturnVoucher voucher = header.getReturnVoucher();
		if (voucher != null) {
			copy.setVoucherNumber(voucher.getVoucherNumber());
			copy.setVoucherAmount(voucher.getVoucherAmount());
			copy.setVoucherExpiryDate(voucher.getExpiryDate());
			copy.setVoucherForfeitedAmount(voucher.getForfeitedAmount()); // 3.7.0, exchange: null on other vouchers
		}
		copy.setNotes(header.getNotes());

		int lineNo = 0;
		for (ReturnLine line : inStoreOrder(lines)) {
			ReturnLineCopyDTO lineCopy = new ReturnLineCopyDTO();
			lineCopy.setLineNo(++lineNo);
			Item item = line.getItem();
			if (item != null) {
				lineCopy.setItemCode(item.getItemCode());
				lineCopy.setItemName(item.getName());
			}
			lineCopy.setQuantity(line.getQuantity());
			lineCopy.setUnitPrice(line.getUnitPrice());
			lineCopy.setUnitPriceIncludingVat(line.getUnitPriceIncludingVat());
			lineCopy.setLineTotal(line.getLineTotal());
			lineCopy.setLineTotalIncludingVat(line.getLineTotalIncludingVat());
			lineCopy.setNotes(line.getNotes());
			if (card != null) {
				lineCopy.setConventionAmount(givenBack(line));
			}
			// 3.7.0, sellers B6 (decision 5): the sold line's seller, as filled by SellerNames
			SalesLine sold = line.getOriginalSalesLine();
			if (sold != null) {
				lineCopy.setSellerCode(sold.getSellerCode());
				lineCopy.setSellerName(sold.getSellerName());
				if (positions != null) { // 3.7.0, exchange 2b: its place in the ticket's copy
					lineCopy.setOriginalLineNo(positions.get(sold.getId()));
				}
			} else if (line.getOriginalLineNo() != null) { // 3.7.0, exchange 2c: another store's line, its snapshot
				lineCopy.setOriginalLineNo(line.getOriginalLineNo());
			}
			copy.getLines().add(lineCopy);
		}
		if (card != null) {
			SalesHeader original = header.getOriginalSalesHeader();
			copy.setConventionCode(card.conventionCode);
			copy.setConventionCardNumber(card.cardNumber);
			copy.setOriginalCompletedDate(original == null ? null : original.getCompletedDate());
			copy.setConventionAmount(sum(copy.getLines().stream().map(ReturnLineCopyDTO::getConventionAmount)));
			copy.setConventionPublicAmount(amount(card.publicAmount)); // B2: what this return took back
			copy.setConventionPaidAmount(amount(card.paidAmount));
		}
		return copy;
	}

	/**
	 * 3.7.0, exchange 2e: the loyalty points a return took ([type, sum] rows as LoyaltyTransactionRepository.pointsOfReturn
	 * reads them): REVERSED the points removed, ADJUSTED the points given back; 0 for a type without a row.
	 */
	public static void loyaltyPoints(ReturnCopyDTO copy, List<Object[]> sums) {
		int reversed = 0;
		int givenBack = 0;
		for (Object[] row : sums == null ? java.util.Collections.<Object[]>emptyList() : sums) {
			int points = row[1] == null ? 0 : ((Number) row[1]).intValue();
			if (row[0] == com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType.REVERSED) {
				reversed += points;
			} else if (row[0] == com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType.ADJUSTED) {
				givenBack += points;
			}
		}
		copy.setLoyaltyPointsReversed(reversed);
		copy.setLoyaltyPointsGivenBack(givenBack);
	}

	/**
	 * 3.7.0, exchange step 2, part 2b: each line of a ticket by id, with its number in the ticket's copy (1, 2, 3... in
	 * the store's order, as {@link #ticket} numbers them).
	 */
	public static Map<Long, Integer> linePositions(List<SalesLine> ticketLines) {
		Map<Long, Integer> positions = new LinkedHashMap<>();
		int lineNo = 0;
		for (SalesLine line : inStoreOrder(ticketLines)) {
			positions.put(line.getId(), ++lineNo);
		}
		return positions;
	}

	/** A millime figure as the copies' numbers travel (a double: 12.345 prints 12.345); null stays null. */
	private static Double amount(BigDecimal value) {
		return value == null ? null : value.doubleValue();
	}

	/**
	 * The part of its original line's convention amount a return line gives back; null when that line did not count.
	 * A whole return gives the whole amount (no division).
	 */
	static Double givenBack(ReturnLine line) {
		SalesLine sold = line.getOriginalSalesLine();
		if (sold == null || sold.getConventionAmount() == null) {
			return null;
		}
		BigDecimal soldQuantity = sold.getQuantity();
		BigDecimal returned = line.getQuantity();
		if (soldQuantity == null || soldQuantity.signum() <= 0 || returned == null || returned.compareTo(soldQuantity) >= 0) {
			return sold.getConventionAmount();
		}
		return sold.getConventionAmount() * returned.doubleValue() / soldQuantity.doubleValue();
	}

	/** The sum of the amounts set, unrounded; null when none is. */
	private static Double sum(Stream<Double> amounts) {
		double total = 0.0;
		boolean any = false;
		for (Double amount : (Iterable<Double>) amounts::iterator) {
			if (amount != null) {
				total += amount;
				any = true;
			}
		}
		return any ? total : null;
	}

	/** A session without scanned tickets (its scanned-tickets entries: only the methods declared at its closing). */
	public static SessionCopyDTO session(CashierSession session, List<SessionCashCount> counts) {
		return session(session, counts, Collections.emptyMap());
	}

	/**
	 * 3.2.0: with the session's scanned tickets per method (ScannedTicketsSummary, sales PENDING and CANCELLED left out,
	 * as the session details): one scannedTickets entry per method met in them or declared at the closing (zeros then).
	 */
	public static SessionCopyDTO session(CashierSession session, List<SessionCashCount> counts,
			Map<String, ScannedTicketsSummary.Method> scanned) {
		return session(session, counts, scanned, null);
	}

	/**
	 * 3.2.0, POS machines step 5: the same with the session's cash movements in and out (cashMovements; zeros without
	 * any). movements null: the field is left out (the head office then counts no movement, as for an older store).
	 */
	public static SessionCopyDTO session(CashierSession session, List<SessionCashCount> counts,
			Map<String, ScannedTicketsSummary.Method> scanned,
			com.digithink.zsretail.store.cashmovement.service.CashMovementTotals movements) {
		SessionCopyDTO copy = new SessionCopyDTO();
		if (movements != null) {
			copy.setCashMovements(new com.digithink.zsretail.core.link.dto.SessionCashMovementsCopyDTO(
					movements.getIn().doubleValue(), movements.getOut().doubleValue()));
		}
		copy.setSessionNumber(session.getSessionNumber());
		copy.setStatus(name(session.getStatus()));
		UserAccount cashier = session.getCashier();
		if (cashier != null) {
			copy.setCashierLogin(cashier.getUsername());
			copy.setCashierName(cashier.getFullName());
		}
		copy.setOpenedAt(session.getOpenedAt());
		copy.setClosedAt(session.getClosedAt());
		copy.setOpeningCash(session.getOpeningCash());
		copy.setRealCash(session.getRealCash());
		copy.setPosUserClosureCash(session.getPosUserClosureCash());
		copy.setResponsibleClosureCash(session.getResponsibleClosureCash());
		UserAccount verifier = session.getVerifiedBy();
		if (verifier != null) {
			copy.setVerifiedByLogin(verifier.getUsername());
			copy.setVerifiedByName(verifier.getFullName());
		}
		copy.setVerifiedAt(session.getVerifiedAt());
		copy.setVerificationNotes(session.getVerificationNotes());

		int lineNo = 0;
		for (SessionCashCount count : inStoreOrder(counts)) {
			SessionCountCopyDTO countCopy = new SessionCountCopyDTO();
			countCopy.setLineNo(++lineNo);
			countCopy.setCounterType(name(count.getCounterType()));
			PaymentMethod method = count.getPaymentMethod();
			if (method != null) {
				countCopy.setPaymentMethodCode(method.getCode());
				countCopy.setPaymentMethodName(method.getName());
			}
			countCopy.setDenominationValue(count.getDenominationValue());
			countCopy.setQuantity(count.getQuantity());
			countCopy.setLineTotal(count.getLineTotal());
			countCopy.setReferenceNumber(count.getReferenceNumber());
			copy.getCounts().add(countCopy);
		}

		Map<String, SessionScannedCopyDTO> scannedCopies = new LinkedHashMap<>();
		for (ScannedTicketsSummary.Method method : (scanned == null ? Collections
				.<String, ScannedTicketsSummary.Method>emptyMap() : scanned).values()) {
			SessionScannedCopyDTO entry = scannedEntry(method.getMethod().getCode());
			entry.setTicketCount((int) method.getCount());
			entry.setFaceTotal(method.getFace().doubleValue());
			entry.setNetTotal(method.getNet().doubleValue());
			scannedCopies.put(entry.getPaymentMethodCode(), entry);
		}
		for (SessionCashCount count : inStoreOrder(counts)) {
			if (ScannedTicketsSummary.isScanned(count.getPaymentMethod())) {
				scannedCopies.putIfAbsent(count.getPaymentMethod().getCode(),
						scannedEntry(count.getPaymentMethod().getCode()));
			}
		}
		copy.setScannedTickets(new ArrayList<>(scannedCopies.values()));
		return copy;
	}

	private static SessionScannedCopyDTO scannedEntry(String code) {
		SessionScannedCopyDTO entry = new SessionScannedCopyDTO();
		entry.setPaymentMethodCode(code);
		entry.setTicketCount(0);
		entry.setFaceTotal(0.0);
		entry.setNetTotal(0.0);
		return entry;
	}

	private static <T extends _BaseEntity> List<T> inStoreOrder(List<T> rows) {
		List<T> sorted = new ArrayList<>(rows == null ? new ArrayList<>() : rows);
		sorted.sort(STORE_ORDER);
		return sorted;
	}

	private static String sessionNumber(CashierSession session) {
		return session == null ? null : session.getSessionNumber();
	}

	private static String name(Enum<?> value) {
		return value == null ? null : value.name();
	}

	/** "First Last", without the missing part; null when both are empty. */
	private static String fullName(String first, String last) {
		String name = ((first == null ? "" : first.trim()) + " " + (last == null ? "" : last.trim())).trim();
		return name.isEmpty() ? null : name;
	}
}
