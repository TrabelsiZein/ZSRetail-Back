package com.digithink.zsretail.headoffice.itemdiscount;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Getter;
import lombok.Setter;

/**
 * 3.12.0 (ZEN): one line of the result of an import of discounts per item (preview, its Excel file), or of one item set or
 * removed by hand. The prices are with VAT; min and max differ when the variants the line decides do. The percentages are the
 * ones the items really have on the start date (their own, else their ERP item number's), 0 for a variant without any beside
 * others with one, null for none at all.
 */
@Getter
@Setter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ItemDiscountLineDTO {

	public enum Status {
		NEW, CHANGED, UNCHANGED, REMOVED, REFUSED,
		/** The same item with the same value as the line {@code params.firstRow}. */
		REPEATED
	}

	/** Its Excel row; null: not in the file (REPLACE stops it), or by hand. */
	private Integer row;
	/** As written in the file. */
	private String reference;
	/** The ERP item number or the item code found. */
	private String code;
	/** The code is an ERP item number: the line decides for {@link #variants} variants. */
	private Boolean itemNumber;
	private String name;
	private String variant;
	private Integer variants;

	private BigDecimal currentPriceMin;
	private BigDecimal currentPriceMax;
	private BigDecimal oldPercentageMin;
	private BigDecimal oldPercentageMax;
	private BigDecimal newPercentageMin;
	private BigDecimal newPercentageMax;
	private BigDecimal finalPriceMin;
	private BigDecimal finalPriceMax;

	private Status status;
	/** Why it is refused. */
	private String reason;
	private Map<String, Object> params = new LinkedHashMap<>();
	private List<Warning> warnings = new ArrayList<>();
	/** A new price on variants of different prices: one percentage per variant. */
	private List<VariantLine> byVariant;

	void warn(String code, Object... keysAndValues) {
		warnings.add(new Warning(code, keysAndValues));
	}

	@Getter
	public static final class Warning {
		private final String code;
		private final Map<String, Object> params = new LinkedHashMap<>();

		Warning(String code, Object... keysAndValues) {
			this.code = code;
			for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
				params.put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
			}
		}
	}

	@Getter
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static final class VariantLine {
		private final String code;
		private final String variant;
		private final BigDecimal currentPrice;
		private final BigDecimal percentage;
		private final BigDecimal finalPrice;

		VariantLine(String code, String variant, BigDecimal currentPrice, BigDecimal percentage, BigDecimal finalPrice) {
			this.code = code;
			this.variant = variant;
			this.currentPrice = currentPrice;
			this.percentage = percentage;
			this.finalPrice = finalPrice;
		}
	}
}
