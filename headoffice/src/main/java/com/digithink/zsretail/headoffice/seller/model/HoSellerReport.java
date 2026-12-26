package com.digithink.zsretail.headoffice.seller.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import lombok.Data;
import lombok.NoArgsConstructor;

/** 3.12.0 (ZEN): what a store that follows last told of its sellers (HeadOfficeHeartbeatDTO.Sellers), one row per store. */
@Entity
@Table(name = "ho_seller_report")
@Data
@NoArgsConstructor
public class HoSellerReport {

	public static final int MARK_LENGTH = 16;

	@Id
	@Column(name = "store_id")
	private Long storeId;

	/** Told back to the store: it tells its sellers again only when they are not these. */
	@Column(nullable = false, length = MARK_LENGTH)
	private String mark;

	/** The JSON of the heartbeat's part, and the cards the store has (ToldSellers). */
	@Nationalized
	@Column(nullable = false, length = Integer.MAX_VALUE)
	private String report;

	@Column(name = "reported_at", nullable = false)
	private LocalDateTime reportedAt;
}
