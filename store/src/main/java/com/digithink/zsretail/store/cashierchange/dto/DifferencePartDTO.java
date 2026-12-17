package com.digithink.zsretail.store.cashierchange.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.9.0, "passation de caisse" step 6 B5: a part of a session's difference, as every screen and export reads it
 * (DifferenceParts, from HolderDifferences): the session details, the tickets X / Z, Écarts de caisse. The parts of a
 * session add up to its differences, at the closing and at the clôture. Absent for a session without a count.
 */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DifferencePartDTO {

	public enum Kind {
		/** The cash, from a count to the next: one cashier's, or shared by those of a stretch without a count. */
		CASHIER,
		/** The cash found by the responsible after the cashier's closing, on who closed. */
		AFTER_CLOSING,
		/** "Autres moyens de paiement (partagé)": what is not cash, nobody's alone. */
		OTHER_METHODS;
	}

	private Kind kind;

	/** Whose it is, in the order they held the drawer; several: shared. */
	private List<String> cashiers;
	private boolean shared;

	/** Who it counts for in "Par caissier": alone, themselves; shared, the last one of the stretch. */
	private Long cashierId;
	private String cashierName;

	/** Its value now (counted - expected): the clôture's once done, else the closing's, else the last count's. */
	private Double difference;

	/** What it adds to the session's difference at the closing, at the clôture; null: not closed, not finally closed. */
	private Double closingDifference;
	private Double finalClosingDifference;

	@JsonIgnore
	public boolean isNothing() {
		return zero(difference) && zero(closingDifference) && zero(finalClosingDifference);
	}

	private static boolean zero(Double value) {
		return value == null || Math.abs(value) < 0.0005;
	}
}
