package com.digithink.zsretail.headoffice.itemdiscount.model;

import java.time.LocalDate;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * 3.12.0 (ZEN): one change of the discounts per item at the head office: an import confirmed, or one item set or removed by
 * hand. Who (created_by the login, user_name the name) and when (created_at), the dates and mode chosen, the counts of the
 * preview; its codes in ho_item_discount_change_line. Written by ItemDiscountJdbc in the transaction of the change itself;
 * nothing changed, nothing written. Created by db/3.12.0/update.sql, section item-discount, in this form
 * (ItemDiscountHistoryTablesTest).
 */
@Entity
@Table(name = "ho_item_discount_change")
@Getter
@Setter
public class HoItemDiscountChange extends _BaseEntity {

	/** IMPORT, SET, REMOVE, CANCEL. */
	@Column(name = "kind", nullable = false, length = 10)
	private String kind;

	@Nationalized
	@Column(name = "user_name", length = 100)
	private String userName;

	/** An import's file. */
	@Nationalized
	@Column(name = "file_name", length = 255)
	private String fileName;

	@Column(name = "start_date", nullable = false)
	private LocalDate startDate;

	/** Empty: permanent. */
	@Column(name = "end_date")
	private LocalDate endDate;

	/** ADD, REPLACE. */
	@Column(name = "mode", nullable = false, length = 10)
	private String mode;

	/** The codes really changed: the lines of the detail. */
	@Column(name = "codes_changed", nullable = false)
	private Integer codesChanged;

	// The lines of the file by status

	@Column(name = "lines_read", nullable = false)
	private Integer linesRead;

	@Column(name = "lines_new", nullable = false)
	private Integer linesNew;

	@Column(name = "lines_changed", nullable = false)
	private Integer linesChanged;

	@Column(name = "lines_unchanged", nullable = false)
	private Integer linesUnchanged;

	@Column(name = "lines_removed", nullable = false)
	private Integer linesRemoved;

	@Column(name = "lines_refused", nullable = false)
	private Integer linesRefused;

	@Column(name = "lines_repeated", nullable = false)
	private Integer linesRepeated;

	/** REPLACE: the codes not in the file whose discount stops. */
	@Column(name = "stopped_not_in_file", nullable = false)
	private Integer stoppedNotInFile;

	// The cancellation

	/** Its codes cancelled since, all of them: the whole change is. Empty: written before a change could be cancelled. */
	@Column(name = "codes_cancelled")
	private Integer codesCancelled;

	/** CANCEL: the change cancelled, whole or some of its codes. */
	@Column(name = "cancels_id")
	private Long cancelsId;
}
