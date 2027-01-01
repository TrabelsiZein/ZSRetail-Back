package com.digithink.zsretail.headoffice.storejob.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.headoffice.storesetting.StoreSettingsState;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.14.0: the last order sent to one store for one value of one ERP job (StoreJobOrder): on or off, its schedule, or one run now. No
 * row: never changed from here. A store that comes back receives the last one; a run only for 15 minutes (HoStoreJobs).
 */
@Entity
@Table(name = "ho_store_job_order", uniqueConstraints = @UniqueConstraint(name = "uk_ho_store_job_order", columnNames = { "store_id",
		"order_code" }))
@Data
@NoArgsConstructor
public class HoStoreJobOrder implements StoreSettingsState.Sent {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "store_id", nullable = false)
	private Long storeId;

	/** EXPORT_TICKETS.enabled, EXPORT_TICKETS.schedule, EXPORT_TICKETS.run... */
	@Column(name = "order_code", nullable = false, length = 64)
	private String code;

	/** true, false, a cron expression, or "now". */
	@Column(name = "order_value", nullable = false, length = 64)
	private String value;

	/** StoreSettingDTO.revision: the time of the order in milliseconds, always growing (a store refuses one made before its database). */
	@Column(nullable = false)
	private long revision;

	@Column(name = "sent_at", nullable = false)
	private LocalDateTime sentAt;

	@Nationalized
	@Column(name = "sent_by", nullable = false)
	private String sentBy;
}
