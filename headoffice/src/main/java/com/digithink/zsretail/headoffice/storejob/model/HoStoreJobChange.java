package com.digithink.zsretail.headoffice.storejob.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.14.0: one action on the ERP jobs of the stores, one line whatever the number of stores: who, when, what, and what each store was
 * sent. Only added, never changed.
 */
@Entity
@Table(name = "ho_store_job_change")
@Data
@NoArgsConstructor
public class HoStoreJobChange {

	public enum Action {
		SWITCHED_ON, SWITCHED_OFF, SCHEDULED, SENT_AGAIN,
		/** The jobs of another store. */
		COPIED,
		/** One run now, in one store. */
		RUN
	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "changed_at", nullable = false)
	private LocalDateTime changedAt;

	@Nationalized
	@Column(name = "changed_by", nullable = false)
	private String changedBy;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private Action action;

	/** Null: several (COPIED). */
	@Enumerated(EnumType.STRING)
	@Column(length = 64)
	private ErpSyncJobType job;

	/** SCHEDULED: the schedule asked for; the one of each store is in {@link #stores}. */
	@Column(length = 64)
	private String schedule;

	/** SCHEDULED for several stores at an hour of the day: the minutes between two of them. */
	@Column(name = "gap_minutes")
	private Integer gapMinutes;

	/** COPIED: the code of the store the jobs come from. */
	@Nationalized
	@Column(name = "from_store", length = 50)
	private String fromStore;

	/** JSON [{storeId, code, name, values: {order code: value}, waiting}] (HoStoreJobHistory.StoreLine), the names of that day. */
	@Nationalized
	@Column(nullable = false, length = Integer.MAX_VALUE)
	private String stores;
}
