package com.digithink.zsretail.headoffice.storesetting.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import lombok.Data;
import lombok.NoArgsConstructor;

/** 3.12.0 (ZEN): what a store last told of its settings (HeadOfficeHeartbeatDTO.StoreSettings), one row per store. */
@Entity
@Table(name = "ho_store_setting_report")
@Data
@NoArgsConstructor
public class HoStoreSettingReport {

	public static final int MARK_LENGTH = 16;

	@Id
	private Long storeId;

	/** Told back to the store: it tells its settings again only when they are not these. */
	@Column(nullable = false, length = MARK_LENGTH)
	private String mark;

	/** The JSON of the heartbeat's part. */
	@Nationalized
	@Column(nullable = false, length = Integer.MAX_VALUE)
	private String report;

	@Column(nullable = false)
	private LocalDateTime reportedAt;
}
