package com.digithink.zsretail.core.loyaltyimport.model;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import lombok.Getter;
import lombok.Setter;

/**
 * 3.7.0, loyalty members step 2b: a line of an import run refused or warned about (severity REFUSED or WARNING): its
 * Excel row, the column concerned (1 to 9; 0 the line), the card as read, the code (LoyaltyImportTexts) and its values
 * (JSON). Written in JDBC batches (LoyaltyImportJdbc), read by page and for the report file. Not a _BaseEntity: up to
 * 500,000 rows per run, no audit columns.
 */
@Entity
@Table(name = "loyalty_import_line", indexes = @Index(name = "ix_loyalty_import_line_run", columnList = "run_id,excel_row"))
@Getter
@Setter
public class LoyaltyImportLine {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "run_id", nullable = false)
	private Long runId;

	@Column(name = "excel_row", nullable = false)
	private Integer excelRow;

	@Column(name = "severity", nullable = false, length = 10)
	private String severity;

	@Column(name = "excel_column")
	private Integer excelColumn;

	@Nationalized
	@Column(name = "card_number", length = 100)
	private String cardNumber;

	@Column(name = "code", nullable = false, length = 60)
	private String code;

	@Nationalized
	@Column(name = "params", length = 1000)
	private String params;
}
