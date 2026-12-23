package com.digithink.zsretail.headoffice.itemdiscount.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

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
 * 3.12.0 (ZEN): a row of item_discount as it was just before a change ended, overwrote or deleted it: what a cancellation puts
 * back, its file, who and when with it.
 */
@Entity
@Table(name = "ho_item_discount_change_row", indexes = {
		@Index(name = "ix_ho_item_discount_change_row", columnList = "change_id,code") })
@Getter
@Setter
public class HoItemDiscountChangeRow {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "change_id", nullable = false)
	private Long changeId;

	@Nationalized
	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "percentage", nullable = false, precision = 2 + ItemDiscount.DECIMALS, scale = ItemDiscount.DECIMALS)
	private BigDecimal percentage;

	@Column(name = "start_date", nullable = false)
	private LocalDate startDate;

	@Column(name = "end_date")
	private LocalDate endDate;

	@Nationalized
	@Column(name = "origin", nullable = false, length = 20)
	private String origin;

	@Nationalized
	@Column(name = "file_name", length = 255)
	private String fileName;

	private Boolean active;

	@Column(name = "created_at")
	private LocalDateTime createdAt;

	@Column(name = "created_by")
	private String createdBy;

	@Column(name = "updated_at")
	private LocalDateTime updatedAt;

	@Column(name = "updated_by")
	private String updatedBy;
}
