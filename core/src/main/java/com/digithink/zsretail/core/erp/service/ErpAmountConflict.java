package com.digithink.zsretail.core.erp.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

import com.digithink.zsretail.erp.api.dto.ErpClosingPaymentDTO;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;

/**
 * 3.6.0: "already in the ERP with a different amount", the one rule for every connector (docs/modules/erp-sync.md). A
 * connector that finds a document already in the ERP posts nothing and says so ({@link ErpOperationResult#isAlreadyInErp},
 * with the ERP's amount and, for a closing, its count). When that amount differs from ours by more than
 * {@link #TOLERANCE}, or the counts differ, the document in the ERP is not ours: the communications log row is a
 * WARNING (ErpSynchronizationManager) and the document keeps the ERP's amount in erp_conflict_amount (it stays
 * TOTALLY_SYNCHED: never posted again, never asked again). Nothing is compared on a document posted now, nor when the
 * connector gives no amount (EMTOP, ZEN): as before.
 * <p>
 * Ours: a ticket's total TTC, a return's total, a closing's payment lines (their sum and their number; never its
 * closingAmount).
 */
public final class ErpAmountConflict {

	/**
	 * 10 millimes: the ERP's own rounding is not a conflict (Business Central works the TTC out again from each line: 0
	 * or 1 millime on every ParaFendri document of the Gremda log, 2026-11-30; a long ticket can add a few).
	 */
	public static final BigDecimal TOLERANCE = new BigDecimal("0.010");

	private ErpAmountConflict() {
	}

	/** The ERP's amount when the ticket it already holds is not ours; null otherwise. */
	public static BigDecimal ofTicket(ErpTicketDTO ticket, ErpOperationResult result) {
		return of(result, ticket == null ? null : ticket.getTotalAmount(), null);
	}

	/** The ERP's amount when the return it already holds is not ours; null otherwise. */
	public static BigDecimal ofReturn(ErpReturnDTO returnDTO, ErpOperationResult result) {
		return of(result, returnDTO == null ? null : returnDTO.getTotalReturnAmount(), null);
	}

	/**
	 * The ERP's receipts when the closing it already holds is not ours (another sum or another number of payment lines
	 * than those we send); null otherwise.
	 */
	public static BigDecimal ofClosing(ErpSessionDTO session, ErpOperationResult result) {
		List<ErpClosingPaymentDTO> payments = session == null ? null : session.getPayments();
		return of(result, paymentsSum(payments), payments == null ? null : payments.size());
	}

	/** Our receipts of a closing: the sum of the payment lines sent (0 without one). */
	public static BigDecimal paymentsSum(List<ErpClosingPaymentDTO> payments) {
		BigDecimal sum = BigDecimal.ZERO;
		if (payments != null) {
			for (ErpClosingPaymentDTO payment : payments) {
				if (payment != null && payment.getAmount() != null) {
					sum = sum.add(payment.getAmount());
				}
			}
		}
		return sum;
	}

	/**
	 * The rule: a success already in the ERP, the ERP's amount and ours known, and they differ by more than
	 * {@link #TOLERANCE} (or both counts known and different): the ERP's amount. Anything else: null (no conflict).
	 */
	static BigDecimal of(ErpOperationResult result, BigDecimal ours, Integer ourCount) {
		if (result == null || !result.isSuccess() || !result.isAlreadyInErp() || result.getErpAmount() == null
				|| ours == null) {
			return null;
		}
		boolean amountDiffers = result.getErpAmount().subtract(ours).abs().compareTo(TOLERANCE) > 0;
		boolean countDiffers = result.getErpCount() != null && ourCount != null
				&& !Objects.equals(result.getErpCount(), ourCount);
		return amountDiffers || countDiffers ? result.getErpAmount() : null;
	}

	/**
	 * The sentence of the WARNING row: "already in the ERP with a different amount: ERP 152.001, ours 22.000" (", ERP 11
	 * payment lines, ours 3" when a count is compared).
	 */
	static String message(ErpOperationResult result, BigDecimal ours, Integer ourCount) {
		StringBuilder text = new StringBuilder("already in the ERP with a different amount: ERP ")
				.append(plain(result.getErpAmount())).append(", ours ").append(plain(ours));
		if (result.getErpCount() != null && ourCount != null) {
			text.append(", ERP ").append(result.getErpCount()).append(" payment lines, ours ").append(ourCount);
		}
		return text.append(": not posted again, to check in the ERP").toString();
	}

	private static String plain(BigDecimal amount) {
		return amount == null ? "-" : amount.setScale(Math.max(3, amount.stripTrailingZeros().scale()),
				java.math.RoundingMode.HALF_UP).toPlainString();
	}
}
