package com.digithink.zsretail.core.model;

import java.math.BigDecimal;
import java.time.LocalDate;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EntityListeners;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import org.hibernate.annotations.Check;
import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.service.ItemDiscounts;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): a discount percentage of an item from a day on, with an end or permanent (docs/modules/pricing.md, "A discount
 * per item"). Never a price: item.unitPrice is not touched. Not a promotion: PricingService gives it as an ERP discount.
 * Which row counts on a day: {@link ItemDiscounts}.
 * <p>
 * Core: a store and a head office both have the table (db/3.12.0/update.sql, in Hibernate's form: ItemDiscountTableTest). The
 * text columns are nvarchar (the driver sends nvarchar parameters: a varchar column would turn a lookup into a scan).
 */
@Entity
@Table(name = "item_discount", uniqueConstraints = @UniqueConstraint(name = "uk_item_discount", columnNames = { "code",
		"start_date" }))
@Check(constraints = "percentage > 0 and percentage < 100")
@EntityListeners(ItemDiscounts.Writes.class)
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class ItemDiscount extends _BaseEntity {

	/** The decimals kept of a percentage. */
	public static final int DECIMALS = 8;

	/** An ERP item number (all its variants) or one item code. */
	@Nationalized
	@Column(name = "code", nullable = false)
	private String code;

	/** Above 0, below 100, 8 decimals kept: 33.38898164 takes 59.900 to 39.900. */
	@Column(name = "percentage", nullable = false, precision = 2 + DECIMALS, scale = DECIMALS)
	private BigDecimal percentage;

	@Column(name = "start_date", nullable = false)
	private LocalDate startDate;

	/** Its last day; empty: permanent. */
	@Column(name = "end_date")
	private LocalDate endDate;

	/** LOCAL, or HEAD_OFFICE for a copy received. Never read from a request. */
	@JsonProperty(access = JsonProperty.Access.READ_ONLY)
	@Enumerated(EnumType.STRING)
	@Column(name = "origin", nullable = false, columnDefinition = "nvarchar(20)")
	private RecordOrigin origin = RecordOrigin.LOCAL;

	/** The Excel file it came from; empty: by hand. */
	@Nationalized
	@Column(name = "file_name")
	private String fileName;
}
