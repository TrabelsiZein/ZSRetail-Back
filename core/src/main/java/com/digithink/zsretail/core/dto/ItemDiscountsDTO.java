package com.digithink.zsretail.core.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 3.12.0 (ZEN): the discount per item of a code: in force today, and planned, by start date (the item card). */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ItemDiscountsDTO {

	/** True for a variant that has them from its ERP item number. */
	private boolean fromItemNumber;

	/** True for a variant whose planned ones, those of this list, are its ERP item number's; false: its own, or none. */
	private boolean plannedFromItemNumber;

	private Discount current;

	private List<Discount> planned = new ArrayList<>();

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static class Discount {

		private BigDecimal percentage;

		private LocalDate startDate;

		/** Null: permanent. */
		private LocalDate endDate;

		/** At the head office only. The file it was imported from; null: by hand. */
		private String fileName;

		/** The login that set it, and when. */
		private String by;

		@JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
		private LocalDateTime at;
	}
}
