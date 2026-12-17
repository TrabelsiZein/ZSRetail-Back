package com.digithink.zsretail.store.dto;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.1.0: the session ticket, built by SessionReportService for GET /cashier-session/{id}/report-ticket: a ticket X for
 * an OPENED session, a ticket Z for a CLOSED or TERMINATED one (docs/modules/cash-sessions.md). Amounts in TND, rounded
 * to the millime; total HT + total VAT + fiscal stamp = total TTC.
 */
@Data
@NoArgsConstructor
public class SessionReportTicketDTO {

	/** "X" (session OPENED) or "Z" (CLOSED or TERMINATED). */
	private String type;

	private Long sessionId;
	private String sessionNumber;
	private SessionStatus status;
	private String cashierName;
	/** 3.2.0, POS machines step 2: the POS machine the session was opened on (its header); null without one. */
	private String posMachineName;

	@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
	private LocalDateTime openedAt;

	/** Null on a ticket X. */
	@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
	private LocalDateTime closedAt;

	private Double openingCash;

	private Sales sales;
	private Returns returns;

	/** Sales total TTC minus every return (simple and voucher). */
	private Double netSales;

	/** PAIEMENTS: what each method took (cash: net of the change given). */
	private List<PaymentLine> payments = new ArrayList<>();

	/** CONTRÔLE: per method, expected; on a ticket Z also the cashier's count and the difference. */
	private List<ControlLine> control = new ArrayList<>();

	/** Step 6: one block per scanned-tickets method with tickets in the session, in the till's order. */
	private List<ScannedTickets> scannedTickets = new ArrayList<>();

	/**
	 * 3.2.0, POS machines step 5: MOUVEMENTS DE CAISSE, the session's cash movements per type (number and total). Absent
	 * from the JSON when the session has none. The cash line of CONTRÔLE already holds them (the expected cash).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private CashMovements cashMovements;

	/**
	 * 3.2.0, the opening amount: the responsible's "Retrait du tiroir" (Remis à la clôture, Laissé dans le tiroir); absent
	 * when the session has none (not verified, or verified before this step).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private com.digithink.zsretail.store.cashmovement.dto.ClosingWithdrawalDTO closingWithdrawal;

	/** 3.2.0, the opening amount: the float proposed at the opening and the écart d'ouverture; absent when none. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private com.digithink.zsretail.store.cashmovement.dto.OpeningFloatDTO openingFloat;

	/** 3.9.0, "passation de caisse" step 5: the cashiers of a session several held, its passations; absent otherwise. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private com.digithink.zsretail.store.cashierchange.dto.SessionCashiersDTO sessionCashiers;

	/**
	 * 3.2.0, the opening amount, on the store ticket and its groups: the sessions' amounts taken at the verification, left
	 * in the drawer and écarts d'ouverture added up; each null when no session has one.
	 */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class DrawerHandover {
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double closingTaken;
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double closingLeft;
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double openingGap;
	}

	/** The responsible's verification, only for a TERMINATED session. */
	private Verification verification;

	/** A payment method of the session's tickets was changed after the closing (PaymentChangeLog). */
	private boolean modifiedAfterClosing;
	private long paymentChangesAfterClosing;

	@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
	private LocalDateTime printedAt;
	private String printedBy;

	@Data
	@NoArgsConstructor
	public static class Sales {
		/** Tickets of the session, PENDING and CANCELLED left out. */
		private long ticketsCount;
		private Double totalHT;
		/** One line per VAT rate, the ticket discount and the loyalty points spread over the rates. */
		private List<VatLine> vatLines = new ArrayList<>();
		private Double totalVat;
		/** The fiscal stamp, on its own line (never a VAT 0 % line). */
		private Double taxStamp;
		private Double totalTTC;
		/** Line discounts (manual, promotions, free items), TTC. */
		private Double lineDiscounts;
		/** Ticket-level discounts (SalesHeader.discountAmount). */
		private Double ticketDiscounts;
		/** Loyalty points spent (SalesHeader.loyaltyDeductionAmount). */
		private Double loyaltyDiscounts;
		private long cancelledCount;
		/** Tickets still pending, on a ticket X only (null on a ticket Z: a session closes without any). */
		private Long pendingCount;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class VatLine {
		private int rate;
		private Double baseHT;
		private Double vatAmount;
		private Double totalTTC;
	}

	@Data
	@NoArgsConstructor
	public static class Returns {
		private long count;
		private long simpleCount;
		/** SIMPLE_RETURN: refunded in cash. */
		private Double simpleAmount;
		private long voucherCount;
		/** RETURN_VOUCHER: given as vouchers. */
		private Double voucherAmount;
		private Double totalAmount;
		/**
		 * 3.7.0, exchange part 1d: "dont échanges", the returns of an exchange (already counted above, under the voucher:
		 * the figures are not changed) and their credit.
		 */
		private long exchangeCount;
		private Double exchangeAmount;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class PaymentLine {
		private String code;
		private String name;
		private boolean cash;
		/** Tickets paid (partly) with this method: a ticket paid with two methods counts under both. */
		private long ticketsCount;
		private Double amount;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class ControlLine {
		private String code;
		private String name;
		private boolean cash;
		/**
		 * Cash: opening cash + cash sales - change - cash refunds; other methods: their payments; a scanned-tickets method
		 * (step 6): the tickets' face total, what the cashier declares.
		 */
		private Double expected;
		/** Null on a ticket X, or when nothing was declared for the method. */
		private Double counted;
		/** counted - expected; null when counted is null. */
		private Double difference;
		/** Step 6: a scanned-tickets method; the three counts below are its number of tickets (null elsewhere). */
		private boolean scanned;
		private Long expectedCount;
		/** Null as counted. */
		private Long countedCount;
		/** countedCount - expectedCount; null when countedCount is null. */
		private Long countDifference;

		public ControlLine(String code, String name, boolean cash, Double expected, Double counted, Double difference) {
			this(code, name, cash, expected, counted, difference, false, null, null, null);
		}
	}

	/**
	 * Step 6: a scanned-tickets method's tickets in the session (sales PENDING and CANCELLED left out): face total =
	 * deduction + excess kept + net, the net being the payments' amount (the PAIEMENTS line of the method).
	 */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class ScannedTickets {
		private String code;
		private String name;
		private long ticketsCount;
		private Double faceTotal;
		private Double deduction;
		private Double excess;
		private Double net;
		private List<Issuer> issuers = new ArrayList<>();
	}

	/** Step 6: one issuer's tickets inside a method. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Issuer {
		private String issuerName;
		private long ticketsCount;
		private Double faceTotal;
	}

	@Data
	@NoArgsConstructor
	public static class Verification {
		private String verifiedBy;

		@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
		private LocalDateTime verifiedAt;

		/** True when the responsible counted per method (RESPONSIBLE rows): lines; false: the session total only. */
		private boolean perMethod;
		private List<ControlLine> lines = new ArrayList<>();
		/** Without RESPONSIBLE rows: every method's expected amount added up. */
		private Double totalExpected;
		/** Without RESPONSIBLE rows: responsibleClosureCash. */
		private Double totalCounted;
		private Double totalDifference;
	}

	/**
	 * 3.2.0, POS machines step 5: the cash movements of the session (or, on the store ticket, of its sessions) per type:
	 * APPORT in, PRELEVEMENT and DEPENSE out; inTotal and outTotal their sums.
	 */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class CashMovements {
		private long apportCount;
		private Double apportTotal;
		private long prelevementCount;
		private Double prelevementTotal;
		private long depenseCount;
		private Double depenseTotal;
		private Double inTotal;
		private Double outTotal;
	}
}
