package com.digithink.zsretail.store.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.1.0: the journal of one day, built by DayJournalService for GET /cashier-session/day-journal: every finished
 * ticket, return and cancelled ticket of that day in time order, with the day's totals (docs/modules/cash-sessions.md,
 * "Journal"). Amounts in TND to the millime; a line's totalHT + totalVat + taxStamp = totalTTC.
 */
@Data
@NoArgsConstructor
public class DayJournalDTO {

	public static final String TICKET = "TICKET";
	public static final String RETURN = "RETURN";
	public static final String CANCELLED = "CANCELLED";

	@JsonFormat(pattern = "yyyy-MM-dd")
	private LocalDate date;

	private String storeName;

	private List<JournalLine> lines = new ArrayList<>();

	private Totals totals;

	/**
	 * 3.2.0, POS machines step 5: the day's cash movements by their own time (not journal lines: the payments of the
	 * lines still add up to net), oldest first; empty without any.
	 */
	private List<com.digithink.zsretail.store.cashmovement.dto.CashMovementDTO> cashMovements = new ArrayList<>();

	/**
	 * Their totals per type (the drawer's in / out; a closing withdrawal, PRELEVEMENT_CLOTURE, never counts there); absent
	 * without any.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private SessionReportTicketDTO.CashMovements cashMovementTotals;

	/**
	 * 3.2.0, the opening amount: the sessions opened that day with a float proposed, their écart d'ouverture (opening cash
	 * - proposed); empty without any.
	 */
	private List<com.digithink.zsretail.store.cashmovement.dto.OpeningFloatDTO> openingFloats = new ArrayList<>();

	/** Their écarts added up; absent without any. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double openingGapTotal;

	@Data
	@NoArgsConstructor
	public static class JournalLine {
		/** A ticket (finished or cancelled): its salesDate, as the sales reports; a return: its returnDate. */
		@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
		private LocalDateTime time;

		private String number;
		/** TICKET, RETURN or CANCELLED. */
		private String type;
		private String sessionNumber;
		private String cashierName;
		/** Null for the passenger customer (PASSENGER_CUSTOMER) and for a return. */
		private String customerName;
		/** Negative for a return, 0 for a cancelled ticket. */
		private Double totalHT;
		private Double totalVat;
		/** The fiscal stamp of a ticket (0 for a return or a cancelled ticket), so that HT + VAT + stamp = TTC. */
		private Double taxStamp;
		private Double totalTTC;
		/**
		 * A ticket: what each method took (cash net of the change); a return: the money given back, negative (a simple
		 * return in cash, a return voucher under the voucher method); a cancelled ticket: none.
		 */
		private List<MethodAmount> payments = new ArrayList<>();

		/**
		 * 3.7.0, exchange part 1d: true on an exchange's return and on its new ticket (the Journal's mark); absent on
		 * every other document.
		 */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Boolean exchange;

		// 3.1.2, the gains (JournalCosts): only where the store keeps its own stock and for read:admin-margins, else absent;
		// absent too when the document has no costed line.

		/** Cost of the goods sold, before VAT, over the costed lines (negative for a return). */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double cost;

		/** Gross margin before VAT: the HT received on the costed lines - their cost (negative for a return). */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double margin;

		/** margin / HT x 100, one decimal; absent with a line without cost or an HT of 0. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double marginPercent;

		/** Lines with no unit cost (sold before 3.1.2 or an item without CMP); the stamp never counts. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Long linesWithoutCost;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class MethodAmount {
		private String methodName;
		private Double amount;
	}

	@Data
	@NoArgsConstructor
	public static class Totals {
		private long ticketsCount;
		private long returnsCount;
		private long cancelledCount;
		/** The finished tickets only (the returns are in returnsAmount). */
		private Double totalHT;
		private Double totalVat;
		private Double taxStamp;
		private Double totalTTC;
		/** The returns' amounts, positive. */
		private Double returnsAmount;
		/** totalTTC - returnsAmount. */
		private Double net;
		/** Per method, the lines' payments added up (returns included): they add up to net. */
		private List<MethodAmount> payments = new ArrayList<>();

		// 3.1.2, the gains (JournalCosts): only where the store keeps its own stock and for read:admin-margins, else absent;
		// absent too when the day has no costed line.

		/** Cost of the goods sold, before VAT, over the costed lines (negative for a return). */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double cost;

		/** Gross margin before VAT: the HT received on the costed lines - their cost (negative for a return). */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double margin;

		/** margin / HT x 100, one decimal; absent with a line without cost or an HT of 0. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double marginPercent;

		/** Lines with no unit cost (sold before 3.1.2 or an item without CMP); the stamp never counts. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Long linesWithoutCost;
	}
}
