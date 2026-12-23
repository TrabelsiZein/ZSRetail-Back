package com.digithink.zsretail.core.link.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): the discounts of one code (an ERP item number or an item code) as they travel to the stores, copies down
 * ITEM_DISCOUNTS (docs/modules/head-office.md, "The discounts per item in the stores"): all its rows still useful, the one in
 * force and the planned ones. They take the place of every row the store has for the code.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ItemDiscountCopyDTO {

	private String code;
	private List<Row> discounts = new ArrayList<>();

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Row {
		private BigDecimal percentage;
		@JsonFormat(shape = JsonFormat.Shape.STRING)
		private LocalDate startDate;
		/** Its last day; null: permanent. */
		@JsonFormat(shape = JsonFormat.Shape.STRING)
		private LocalDate endDate;
	}
}
