package com.digithink.zsretail.store.cashierchange.dto;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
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

	/** The amounts taken off, the counts kept ("Voir montants session", SessionAmounts). */
	public SessionCashiersDTO hideAmounts() {
		cashiers.forEach(cashier -> {
			cashier.setSalesAmount(null);
			cashier.setReturnsAmount(null);
		});
		return this;
	}

	/** What one cashier did in this session: their tickets (neither pending nor cancelled) and their returns. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Figures {
		private Long cashierId;
		private String name;
		private long ticketsCount;
		private Double salesAmount;
		private long returnsCount;
		private Double returnsAmount;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Change {
		private LocalDateTime changedAt;
		private CashierChangeType type;
		/** Who held the drawer, who holds it from then; null: nobody. */
		private String fromName;
		private String toName;
		private String recordedByName;
	}
}
