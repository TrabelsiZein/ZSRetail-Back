package com.digithink.zsretail.store.service;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.ExchangeRequestDTO;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.exception.ExchangeRefusal;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange part 1b (docs/roadmap/exchange.md): the customer gives goods back and takes others in one operation,
 * one transaction, both or nothing. The return is made by {@link ReturnHeaderService#processReturnForExchange} (a voucher
 * return: the voucher is the credit, made even while RETURN_VOUCHER_ENABLED is off), then the new ticket by
 * {@link SalesHeaderService#processExchangeSale}, paid with that voucher for min(credit, total) plus the customer's
 * payments for the difference. The rest of a credit bigger than the ticket stays on the voucher (a real voucher, printed)
 * when the voucher is allowed; else the customer gives it up (forfeitConfirmed), kept on the voucher, closed. Never money
 * back. The return and the ticket name each other; the return keeps its type RETURN_VOUCHER (the ERP export, the closing
 * and the tickets X / Z read it as any voucher return). EXCHANGE_DONE once committed. A store only.
 */
@Service
@Log4j2
public class ExchangeService {

	/** The seeded return voucher method's code (ZZDataInitializer). */
	static final String VOUCHER_METHOD_CODE = "RETURN_VOUCHER";

	/** What became of the credit left after the new ticket. */
	public enum RestMode {
		/** The credit was used up by the new ticket. */
		NONE,
		/** The return voucher allowed: the rest stays on the voucher (the till prints it). */
		KEPT_AS_VOUCHER,
		/** The return voucher not allowed: the customer gave it up (forfeitedAmount on the voucher, closed). */
		FORFEITED
	}

	/** The outcome of an exchange, for its answer. */
	public static final class Result {
		private final ReturnHeader returnHeader;
		private final SalesHeader sale;
		private final ReturnVoucher voucher;
		private final double credit;
		private final double creditUsed;
		private final double differencePaid;
		private final double rest;
		private final RestMode restMode;

		Result(ReturnHeader returnHeader, SalesHeader sale, ReturnVoucher voucher, double credit, double creditUsed,
				double differencePaid, double rest, RestMode restMode) {
			this.returnHeader = returnHeader;
			this.sale = sale;
			this.voucher = voucher;
			this.credit = credit;
			this.creditUsed = creditUsed;
			this.differencePaid = differencePaid;
			this.rest = rest;
			this.restMode = restMode;
		}

		public ReturnHeader getReturnHeader() {
			return returnHeader;
		}

		public SalesHeader getSale() {
			return sale;
		}

		public ReturnVoucher getVoucher() {
			return voucher;
		}

		/** The goods given back, as the return's total (the voucher's amount). */
		public double getCredit() {
			return credit;
		}

		/** The part of the credit that paid the new ticket: min(credit, total). */
		public double getCreditUsed() {
			return creditUsed;
		}

		/** The new ticket's total less the credit used: what the customer paid (0 when the credit covers it). */
		public double getDifferencePaid() {
			return differencePaid;
		}

		/** The credit left after the new ticket: kept as a voucher, given up, or 0. */
		public double getRest() {
			return rest;
		}

		public RestMode getRestMode() {
			return restMode;
		}
	}

	@Autowired
	private ReturnHeaderService returnHeaderService;

	@Autowired
	private SalesHeaderService salesHeaderService;

	@Autowired
	private ReturnVoucherService returnVoucherService;

	@Autowired
	private PaymentMethodRepository paymentMethodRepository;

	@Autowired
	private TillRightsGuard tillRightsGuard;

	@Autowired(required = false)
	private TillEvents tillEvents;

	/** 3.7.0, exchange step 2, part 2c: a ticket of another store (absent on a store without a head office). */
	@Autowired(required = false)
	private ForeignReturnService foreignReturnService;

	/** 3.7.0, exchange step 2, part 2d: the head office's check of a return of an own ticket (absent without a sales push). */
	@Autowired(required = false)
	private OwnReturnGuard ownReturnGuard;

	@Transactional(rollbackFor = Exception.class)
	public Result exchange(ExchangeRequestDTO request, UserAccount currentUser) throws Exception {
		ProcessReturnRequestDTO returnRequest = request == null ? null : request.getReturnRequest();
		ProcessSaleRequestDTO saleRequest = request == null ? null : request.getSaleRequest();

		// The checks that need nothing saved first
		if (!returnHeaderService.isExchangeEnabled()) {
			throw new ExchangeRefusal(409, ExchangeRefusal.NOT_ENABLED, "The exchange is not enabled");
		}
		if (returnRequest == null || blank(returnRequest.getTicketNumber()) || returnRequest.getReturnLines() == null
				|| returnRequest.getReturnLines().isEmpty()) {
			throw new ExchangeRefusal(400, ExchangeRefusal.RETURN_REQUIRED,
					"An exchange needs the ticket and at least one line given back");
		}
		if (!hasNewItem(saleRequest)) {
			throw new ExchangeRefusal(400, ExchangeRefusal.NO_NEW_ITEM, "An exchange needs at least one new item");
		}
		PaymentMethod voucherMethod = voucherMethod();
		if (voucherMethod == null) {
			throw new ExchangeRefusal(409, ExchangeRefusal.VOUCHER_METHOD_MISSING,
					"The store has no return voucher payment method (type RETURN_VOUCHER)");
		}
		boolean voucherAllowed = returnHeaderService.isReturnVoucherEnabled();
		log.info("Exchange of ticket {} by {}", returnRequest.getTicketNumber(), currentUser.getUsername());

		// 1. The return, with its voucher: the credit
		// 3.7.0, exchange 2c: a ticket that is not this store's while the store takes part in the exchanges between
		// stores: the head office's (call 1 again), its own return; doProcessReturn is not used for it
		boolean foreign = foreignReturnService != null && foreignReturnService.handles(returnRequest.getTicketNumber());
		ReturnHeader returned = foreign ? foreignReturnService.processForeignReturn(returnRequest, currentUser)
				: returnHeaderService.processReturnForExchange(returnRequest, currentUser);
		ReturnVoucher voucher = returned.getReturnVoucher();
		double credit = Quantities.roundAmount(returned.getTotalReturnAmount() == null ? 0.0 : returned.getTotalReturnAmount());
		double total = Quantities.roundAmount(saleRequest.getTotalAmount() == null ? 0.0 : saleRequest.getTotalAmount());
		double creditUsed = Math.max(0.0, Math.min(credit, total));
		double rest = Quantities.roundAmount(credit - creditUsed);
		List<ProcessSaleRequestDTO.PaymentDTO> customerPayments = saleRequest.getPayments() == null ? new ArrayList<>()
				: new ArrayList<>(saleRequest.getPayments());

		// 2. Refused before the sale: the rollback leaves nothing (the return included)
		if (creditUsed >= total && !customerPayments.isEmpty()) {
			throw new ExchangeRefusal(400, ExchangeRefusal.PAYMENT_NOT_NEEDED,
					"The credit covers the new ticket: no payment of the customer is taken", "credit", credit, "total",
					total);
		}
		if (rest > 0.0 && !voucherAllowed && !Boolean.TRUE.equals(request.getForfeitConfirmed())) {
			throw new ExchangeRefusal(409, ExchangeRefusal.FORFEIT_NOT_CONFIRMED,
					"The return voucher is not allowed: the customer gives up " + rest + " (to confirm)", "amount", rest,
					"credit", credit, "total", total);
		}
		// 3.9.1: the rest kept as a voucher is a voucher given to the customer: its right. Nothing given back (no rest, or
		// the rest given up): MAKE_RETURN alone, already checked by the return
		if (rest > 0.0 && voucherAllowed) {
			tillRightsGuard.checkReturnType(returnRequest, BadgePermission.ISSUE_RETURN_VOUCHER, currentUser,
					returned.getCashierSession(), "EXCHANGE of " + returnRequest.getTicketNumber());
		}

		// 3. The new ticket: the voucher first, then the customer's payments; the member of the ticket given back
		List<ProcessSaleRequestDTO.PaymentDTO> payments = new ArrayList<>();
		if (creditUsed > 0.0) {
			ProcessSaleRequestDTO.PaymentDTO voucherPayment = new ProcessSaleRequestDTO.PaymentDTO();
			voucherPayment.setPaymentMethodId(voucherMethod.getId());
			voucherPayment.setAmount(creditUsed);
			voucherPayment.setReference(voucher.getVoucherNumber());
			payments.add(voucherPayment);
		}
		payments.addAll(customerPayments);
		saleRequest.setPayments(payments);
		SalesHeader original = returned.getOriginalSalesHeader();
		// 2e: a ticket of another store, this store's member of its card (it earns as on any exchange)
		saleRequest.setLoyaltyMemberId(foreign ? foreignReturnService.memberIdOf(returned)
				: original != null && original.getLoyaltyMember() != null ? original.getLoyaltyMember().getId() : null);
		SalesHeader sale = salesHeaderService.processExchangeSale(saleRequest, currentUser, returned);

		// 4. The rest, then the link
		RestMode restMode = RestMode.NONE;
		if (rest > 0.0) {
			if (voucherAllowed) {
				restMode = RestMode.KEPT_AS_VOUCHER;
			} else {
				returnVoucherService.forfeitRest(voucher);
				restMode = RestMode.FORFEITED;
			}
		}
		returned.setExchangeSalesHeaderId(sale.getId());
		returned = returnHeaderService.save(returned);

		// 5. 3.7.0, exchange 2c: a ticket of another store, the head office checks and saves the return (call 2), the
		// last step before the commit: not answered or refused, everything above is rolled back
		if (foreign) {
			foreignReturnService.confirm(returned, sale.getSalesNumber());
		} else if (ownReturnGuard != null) {
			// 2d: this store's own ticket, the same call; refused over what is left (another store took it back), all
			// rolls back; the head office offline, the exchange goes on
			ownReturnGuard.confirm(returned);
		}

		double differencePaid = Quantities.roundAmount(Math.max(0.0, total - creditUsed));
		if (tillEvents != null) {
			tillEvents.exchangeDone(returned, sale, credit, differencePaid, rest, restMode == RestMode.KEPT_AS_VOUCHER,
					voucher.getVoucherNumber());
		}
		log.info("Exchange done: return {}, ticket {}, credit {}, total {}, rest {} ({})", returned.getReturnNumber(),
				sale.getSalesNumber(), credit, total, rest, restMode);
		return new Result(returned, sale, voucher, credit, creditUsed, differencePaid, rest, restMode);
	}

	/** At least one line with an item and a quantity above 0 (the tax stamp is added by the sale, never sent). */
	static boolean hasNewItem(ProcessSaleRequestDTO saleRequest) {
		if (saleRequest == null || saleRequest.getLines() == null) {
			return false;
		}
		for (ProcessSaleRequestDTO.SaleLineDTO line : saleRequest.getLines()) {
			if (line != null && line.getItemId() != null && line.getQuantity() != null && line.getQuantity().signum() > 0) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The return voucher method: the seeded one (code RETURN_VOUCHER), else the first of that type, an active one first.
	 * Whether the till shows it does not matter. Null: none.
	 */
	PaymentMethod voucherMethod() {
		PaymentMethod seeded = paymentMethodRepository.findByCode(VOUCHER_METHOD_CODE).orElse(null);
		if (seeded != null && seeded.getType() == PaymentMethodType.RETURN_VOUCHER) {
			return seeded;
		}
		PaymentMethod found = null;
		for (PaymentMethod method : paymentMethodRepository.findAll()) {
			if (method.getType() == PaymentMethodType.RETURN_VOUCHER
					&& (found == null || (!Boolean.TRUE.equals(found.getActive()) && Boolean.TRUE.equals(method.getActive())))) {
				found = method;
			}
		}
		return found;
	}

	private static boolean blank(String text) {
		return text == null || text.trim().isEmpty();
	}
}
