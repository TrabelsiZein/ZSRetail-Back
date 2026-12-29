package com.digithink.zsretail.headoffice.storesetting.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import lombok.Data;
import lombok.NoArgsConstructor;

/** 3.13.0: what a store last told of its company information (HeadOfficeHeartbeatDTO.companyInfo), one row per store. */
@Entity
@Table(name = "ho_company_info_report")
@Data
@NoArgsConstructor
public class HoCompanyInfoReport {

	@Id
	private Long storeId;

	/** Told back to the store: it tells its company information again only when it is not this one. */
	@Column(nullable = false, length = HoStoreSettingReport.MARK_LENGTH)
	private String mark;

	/** The JSON of the heartbeat's part. */
	@Nationalized
	@Column(nullable = false, length = Integer.MAX_VALUE)
	private String report;

	@Column(nullable = false)
	private LocalDateTime reportedAt;
}
