package com.digithink.zsretail.store.cashierchange.dto;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.store.cashcount.dto.CountedDenominationDTO;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.digithink.zsretail.store.cashierchange.model.CountState;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.9.0, "passation de caisse" step 5: the cashiers of a session that several held (SessionCashiers): the session
 * details, the session ticket X / Z, the cashier's closing ticket. Absent from each of them for any other session.
 */
@Data
@NoArgsConstructor
public class SessionCashiersDTO {

	/** How many times the drawer came to another cashier. */
	private int passations;

	/** In the order they first held the drawer. */
	private List<Figures> cashiers = new ArrayList<>();

	/** Every line of cashier_change, the oldest first; with the session details only. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private List<Change> changes;

	/**
	 * Step 6 B5: the session's difference in its parts (DifferenceParts); absent without a count, from the closing ticket,
	 * and while the amounts are hidden.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private List<DifferencePartDTO> differenceParts;

	/** The amounts taken off, the counts kept ("Voir montants session", SessionAmounts). */
	public SessionCashiersDTO hideAmounts() {
		cashiers.forEach(cashier -> {
			cashier.setSalesAmount(null);
			cashier.setReturnsAmount(null);
			cashier.setCashDifference(null);
		});
		differenceParts = null;
		if (changes != null) {
			changes.forEach(Change::hideAmounts);
		}
		return this;
	}

	/** What one cashier did in this session: their tickets (neither pending nor cancelled) and their returns. */
	@Data
	@NoArgsConstructor
	public static class Figures {
		private Long cashierId;
		private String name;
		private long ticketsCount;
		private Double salesAmount;
		private long returnsCount;
		private Double returnsAmount;
		/** Step 6 B5: the sum of the cash parts that are theirs alone, the closing's included; absent without any. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double cashDifference;

		public Figures(Long cashierId, String name, long ticketsCount, Double salesAmount, long returnsCount,
				Double returnsAmount) {
			this.cashierId = cashierId;
			this.name = name;
			this.ticketsCount = ticketsCount;
			this.salesAmount = salesAmount;
			this.returnsCount = returnsCount;
			this.returnsAmount = returnsAmount;
		}
	}

	@Data
	@NoArgsConstructor
	public static class Change {
		/** The line of cashier_change, to find its detail; not sent. */
		@JsonIgnore
		private Long id;
		private LocalDateTime changedAt;
		private CashierChangeType type;
		/** Who held the drawer, who holds it from then; null: nobody. */
		private String fromName;
		private String toName;
		private String recordedByName;
		/** Step 6 B5: the count of the passation; absent when none was asked. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private CountState countState;
		/** COUNTED by the next cashier, in the place of countedForName. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Boolean countedByNext;
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private String countedByName;
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private String countedForName;
		/** The cash counted; the cash it should have been and the difference, both since the count before. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double countedCash;
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double countExpectedCash;
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Double countDifference;
		/** 3.11.0: the notes and coins of countedCash; absent for a count typed as a total. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private List<CountedDenominationDTO> cashCountDetail;

		public Change(LocalDateTime changedAt, CashierChangeType type, String fromName, String toName,
				String recordedByName) {
			this.changedAt = changedAt;
			this.type = type;
			this.fromName = fromName;
			this.toName = toName;
			this.recordedByName = recordedByName;
		}

		private void hideAmounts() {
			countedCash = null;
			countExpectedCash = null;
			countDifference = null;
			cashCountDetail = null;
		}
	}
}
