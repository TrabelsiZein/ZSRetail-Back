package com.digithink.zsretail.core.dto;

import java.math.BigDecimal;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 3.11.0, cash counted by notes and coins: one note or coin of the store's list, as GET /config gives it to the till. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CashDenominationDTO {

	/** NOTE or COIN. */
	private String type;

	/** In dinars, 3 decimals at most (0.050). */
	private BigDecimal value;
}
