package com.digithink.zsretail.core.loyaltyimport.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * 3.7.0, loyalty members step 2b: one run of the members import (a dry run or a real one), its record kept: who
 * (created_by: the login, user_name: the name), when, the file, the function given, its status and phase while it runs,
 * its counts, and why it failed. Written and read by LoyaltyImportJdbc; its lines in loyalty_import_line. Created by
 * db/3.7.0/update.sql, section loyalty-import, in this form (LoyaltyImportTablesTest).
 */
@Entity
@Table(name = "loyalty_import_run")
@Getter
@Setter
public class LoyaltyImportRun extends _BaseEntity {

	@Nationalized
	@Column(name = "file_name", length = 255)
	private String fileName;

	@Column(name = "file_size")
	private Long fileSize;

	@Column(name = "dry_run", nullable = false)
	private Boolean dryRun;

	/** RUNNING, DONE, FAILED, INTERRUPTED. */
	@Column(name = "status", nullable = false, length = 20)
	private String status;

	/** READING, CHECKING, WRITING, DONE. */
	@Column(name = "phase", length = 20)
	private String phase;

	@Nationalized
	@Column(name = "user_name", length = 100)
	private String userName;

	@Column(name = "member_function_id")
	private Long memberFunctionId;

	@Nationalized
	@Column(name = "member_function_name", length = 100)
	private String memberFunctionName;

	@Column(name = "started_at")
	private LocalDateTime startedAt;

	@Column(name = "ended_at")
	private LocalDateTime endedAt;

	@Column(name = "lines_read")
	private Integer linesRead;

	/** A real run: the members created; a dry run: the members that would be. */
	@Column(name = "imported")
	private Integer imported;

	@Column(name = "refused")
	private Integer refused;

	/** The lines imported (or to import) with at least one warning. */
	@Column(name = "warnings")
	private Integer warnings;

	@Column(name = "progress_done")
	private Integer progressDone;

	@Column(name = "progress_total")
	private Integer progressTotal;

	@Column(name = "error_code", length = 60)
	private String errorCode;

	@Nationalized
	@Column(name = "error_params", length = 1000)
	private String errorParams;
}
