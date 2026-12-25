package com.digithink.zsretail.core.link.dto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): the sellers a head office gives to one store: one record of the copies down SELLERS, the whole list of the active
 * sellers addressed to that store, so "not in the list" always means "not active there". The version is made from the content: the
 * same list has the same version, whatever the database it comes from.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class SellerListDTO {

	/** The code of the one record. */
	public static final String CODE = "ALL";

	private String code = CODE;

	private String version;

	private List<Seller> sellers = new ArrayList<>();

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Seller {
		/** The head office's seller, whatever his code or his name become; not his id, which a restored backup gives again. */
		private String key;
		private String code;
		private String name;
		private String cardNumber;
	}

	/** These sellers sorted by code, with their version. */
	public static SellerListDTO of(Collection<Seller> sellers) {
		SellerListDTO list = new SellerListDTO();
		list.sellers = new ArrayList<>(sellers);
		list.sellers.sort(Comparator.comparing(Seller::getCode));
		StringBuilder content = new StringBuilder();
		for (Seller seller : list.sellers) {
			for (String part : new String[] { seller.key, seller.code, seller.name, seller.cardNumber }) {
				content.append(part.length()).append(':').append(part);
			}
		}
		list.version = mark(content.toString());
		return list;
	}

	/** 16 characters of the SHA-256 of a text. */
	public static String mark(String content) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
			StringBuilder text = new StringBuilder();
			for (int i = 0; i < 8; i++) {
				text.append(String.format("%02x", hash[i]));
			}
			return text.toString();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
