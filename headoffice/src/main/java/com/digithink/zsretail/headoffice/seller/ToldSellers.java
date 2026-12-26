package com.digithink.zsretail.headoffice.seller;

import java.util.Map;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.SellerListDTO;
import com.digithink.zsretail.headoffice.seller.model.HoSellerReport;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 3.13.0: what {@link HoSellerReport#getReport} holds: what the store told, and the cards it has. A store does not tell its cards; it
 * tells the version of the list it applied, and when that is its present list the head office knows them
 * ({@link HoSellerLists#heartbeat}).
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
class ToldSellers extends HeadOfficeHeartbeatDTO.Sellers {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	/** The card of each seller of the last list the store is known to have, by his key; null: none is known yet. */
	private Map<String, String> cards;

	/** What a store tells now, with the cards known before: it keeps them until another list, after a restart too. */
	static ToldSellers of(HeadOfficeHeartbeatDTO.Sellers report, ToldSellers before) {
		ToldSellers told = MAPPER.convertValue(report, ToldSellers.class);
		told.setCards(before == null ? null : before.getCards());
		return told;
	}

	/** Null: no row, or a text nobody can read. */
	static ToldSellers read(HoSellerReport row) {
		try {
			return row == null || row.getReport() == null ? null : MAPPER.readValue(row.getReport(), ToldSellers.class);
		} catch (JsonProcessingException e) {
			return null;
		}
	}

	String write() {
		try {
			return MAPPER.writeValueAsString(this);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The store has this list: its cards are these. False: nothing new, or it has another list. */
	boolean learn(SellerListDTO present) {
		if (!present.getVersion().equals(getVersion())) {
			return false;
		}
		Map<String, String> now = present.getSellers().stream()
				.collect(Collectors.toMap(SellerListDTO.Seller::getKey, SellerListDTO.Seller::getCardNumber));
		if (now.equals(cards)) {
			return false;
		}
		cards = now;
		return true;
	}

	boolean hasCard(SellerListDTO.Seller seller) {
		return cards != null && seller.getCardNumber().equals(cards.get(seller.getKey()));
	}
}
