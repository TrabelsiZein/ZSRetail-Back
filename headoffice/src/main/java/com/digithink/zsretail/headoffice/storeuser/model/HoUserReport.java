package com.digithink.zsretail.headoffice.storeuser.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import lombok.Data;
import lombok.NoArgsConstructor;

/** 3.13.0: what a store that follows last told of its users and its roles (HeadOfficeHeartbeatDTO.Users), one row per store. */
@Entity
@Table(name = "ho_user_report")
@Data
@NoArgsConstructor
public class HoUserReport {

	public static final int MARK_LENGTH = 16;

	@Id
	@Column(name = "store_id")
	private Long storeId;

	/** Told back to the store: it tells its users again only when they are not these. */
	@Column(nullable = false, length = MARK_LENGTH)
	private String mark;

	/** The JSON of the heartbeat's part: no password, no badge code. */
	@Nationalized
	@Column(nullable = false, length = Integer.MAX_VALUE)
	private String report;

	@Column(name = "reported_at", nullable = false)
	private LocalDateTime reportedAt;
}
