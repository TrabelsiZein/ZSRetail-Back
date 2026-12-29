package com.digithink.zsretail.headoffice.storeuser.model;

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

/** 3.13.0: one row, created when a user validates the list of the users and the roles. No row: nothing is sent to the stores. */
@Entity
@Table(name = "ho_user_list")
@Data
@NoArgsConstructor
public class HoUserList {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "validated_at", nullable = false)
	private LocalDateTime validatedAt;

	@Nationalized
	@Column(name = "validated_by", nullable = false)
	private String validatedBy;
}
