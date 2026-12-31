package com.digithink.zsretail.headoffice.storejob.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.Nationalized;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.14.0: what a store last told of its ERP jobs, one row per store: the jobs with their last run (only when something changed), the
 * documents waiting and the memory of its Tomcat (every heartbeat; only the columns changed are written).
 */
@Entity
@Table(name = "ho_store_job_report")
@DynamicUpdate
@Data
@NoArgsConstructor
public class HoStoreJobReport {

	public static final int MARK_LENGTH = 16;

	@Id
	@Column(name = "store_id")
	private Long storeId;

	/** Told back to the store: it tells its jobs again only when they are not these. Null: not told yet. */
	@Column(length = MARK_LENGTH)
	private String mark;

	/** The JSON of HeadOfficeHeartbeatDTO.StoreJobs, without the documents waiting. */
	@Nationalized
	@Column(length = Integer.MAX_VALUE)
	private String report;

	@Column(name = "reported_at")
	private LocalDateTime reportedAt;

	/** JSON {export: number}; an export the store could not count is absent. */
	@Column(length = 1000)
	private String waiting;

	@Column(name = "waiting_at")
	private LocalDateTime waitingAt;

	@Column(name = "memory_used_mb")
	private Long memoryUsedMb;

	/** Null: the store knows no limit. */
	@Column(name = "memory_max_mb")
	private Long memoryMaxMb;

	@Column(name = "memory_at")
	private LocalDateTime memoryAt;
}
