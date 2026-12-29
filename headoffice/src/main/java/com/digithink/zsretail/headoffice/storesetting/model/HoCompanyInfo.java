package com.digithink.zsretail.headoffice.storesetting.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 3.13.0: one field of the company information for the stores (CompanyField), never the head office's own company_information. No
 * row: the field was never set here and nothing of it is sent.
 */
@Entity
@Table(name = "ho_company_info")
@Data
@NoArgsConstructor
public class HoCompanyInfo {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** CompanyField.code. */
	@Column(nullable = false, unique = true, length = 32)
	private String code;

	/** Empty: none. The logo: its mark (CompanyField.told), so nothing but its sending reads the image. */
	@Nationalized
	@Column(name = "field_value", nullable = false, length = 1000)
	private String value;

	/** The image of the logo (a data URL); null for every other field, and without a logo. */
	@Column(length = Integer.MAX_VALUE)
	@ToString.Exclude
	private String logo;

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
