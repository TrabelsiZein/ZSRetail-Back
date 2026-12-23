package com.digithink.zsretail.headoffice.itemdiscount.model;

import java.math.BigDecimal;
import java.time.LocalDate;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model.ItemDiscount;

import lombok.Getter;
import lombok.Setter;

/**
 * 3.12.0 (ZEN): one code (an ERP item number or an item code) a change of the discounts per item really changed: its own
 * percentage and dates on the start date before and after, empty when it had, or has, none. Up to tens of thousands per
 * import: no audit columns (its HoItemDiscountChange has them).
 */
@Entity
@Table(name = "ho_item_discount_change_line", indexes = {
		@Index(name = "ix_ho_item_discount_change_line", columnList = "change_id,id"),
		@Index(name = "ix_ho_item_discount_change_line_code", columnList = "code"),
		@Index(name = "ix_ho_item_discount_change_line_typed", columnList = "line_code") })
@Getter
@Setter
public class HoItemDiscountChangeLine {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "change_id", nullable = false)
	private Long changeId;

	@Nationalized
	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "old_percentage", precision = 2 + ItemDiscount.DECIMALS, scale = ItemDiscount.DECIMALS)
	private BigDecimal oldPercentage;

	@Column(name = "old_start_date")
	private LocalDate oldStartDate;

	@Column(name = "old_end_date")
	private LocalDate oldEndDate;

	@Column(name = "new_percentage", precision = 2 + ItemDiscount.DECIMALS, scale = ItemDiscount.DECIMALS)
	private BigDecimal newPercentage;

	@Column(name = "new_start_date")
	private LocalDate newStartDate;

	@Column(name = "new_end_date")
	private LocalDate newEndDate;

	/** The percentages planned after the start date that were deleted. */
	@Column(name = "planned_deleted", nullable = false)
	private Integer plannedDeleted;

	/** The code of the line that decided it: an ERP item number for the variants its line stopped or set, cancelled with it. */
	@Nationalized
	@Column(name = "line_code")
	private String lineCode;

	/** The change (CANCEL) that gave this code its rows of before back. */
	@Column(name = "cancelled_id")
	private Long cancelledId;
}
