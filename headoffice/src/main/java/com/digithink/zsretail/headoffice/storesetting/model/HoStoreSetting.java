package com.digithink.zsretail.headoffice.storesetting.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.headoffice.storesetting.StoreSettingsState;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): the value of one setting for the stores, never in the head office's own general_setup. No row: the setting was
 * never set here and nothing of it is sent.
 */
@Entity
@Table(name = "ho_store_setting")
@Data
@NoArgsConstructor
public class HoStoreSetting implements StoreSettingsState.Sent {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** The general_setup code of the stores (StoreSettingCatalogue). */
	@Column(nullable = false, unique = true, length = 64)
	private String code;

	/** Empty: no limit, none (the settings that allow it). */
	@Nationalized
	@Column(name = "setting_value", nullable = false)
	private String value;

	/** StoreSettingDTO.revision: raised by each change and each "send again". */
	@Column(nullable = false)
	private long revision;

	/** The last change, or the last "send again". */
	@Column(nullable = false)
	private LocalDateTime changedAt;

	@Nationalized
	@Column(nullable = false)
	private String changedBy;
}
