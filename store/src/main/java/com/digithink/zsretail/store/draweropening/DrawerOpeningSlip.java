package com.digithink.zsretail.store.draweropening;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 3.9.0: an opening of the drawer already recorded: what its slip prints. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DrawerOpeningSlip {

	@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
	private LocalDateTime openedAt;
	private String userName;
	private String sessionNumber;
	/** The POS machine of the PC that prints, else the session's; null without one. */
	private String posMachineName;
}
