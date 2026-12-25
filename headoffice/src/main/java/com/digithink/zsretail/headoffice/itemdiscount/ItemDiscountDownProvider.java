package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.core.service.ItemDiscountRows.key;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.link.dto.ItemDiscountCopyDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.service.ItemDiscountRows.Row;
import com.digithink.zsretail.core.service.ItemDiscountRows;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.DownDomainProvider;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.12.0 (ZEN): the discounts per item on the copies down, domain ITEM_DISCOUNTS (docs/modules/head-office.md, "The discounts
 * per item in the stores"). A record is a code with its row in force and its planned ones; a code without any is answered as
 * removed. Every store gets every code: one without the item keeps the discount until the item arrives. The changes are
 * recorded by {@link ItemDiscountChanges}.
 */
@Component
public class ItemDiscountDownProvider implements DownDomainProvider {

	private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

	private final ItemDiscountRows rows;

	public ItemDiscountDownProvider(JdbcTemplate jdbc) {
		this.rows = new ItemDiscountRows(jdbc);
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.ITEM_DISCOUNTS;
	}

	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		Map<String, ItemDiscountCopyDTO> found = byCode(codes);
		Map<String, JsonNode> copies = new HashMap<>();
		for (String code : codes) {
			ItemDiscountCopyDTO copy = found.get(key(code));
			if (copy != null) {
				copies.put(code, MAPPER.valueToTree(new ItemDiscountCopyDTO(code, copy.getDiscounts())));
			}
		}
		return copies;
	}

	/** The start's backfill: the discounts written before the stores received them. */
	@Override
	public Map<String, StoreTargets> currentTargets() {
		Map<String, StoreTargets> targets = new LinkedHashMap<>();
		byCode(null).values().forEach(copy -> targets.put(copy.getCode(), StoreTargets.all()));
		return targets;
	}

	private Map<String, ItemDiscountCopyDTO> byCode(Collection<String> codes) {
		Map<String, ItemDiscountCopyDTO> found = new LinkedHashMap<>();
		for (Row row : rows.live(LocalDate.now(), codes)) {
			found.computeIfAbsent(key(row.code), k -> new ItemDiscountCopyDTO(row.code, new ArrayList<>())).getDiscounts()
					.add(new ItemDiscountCopyDTO.Row(row.percentage, row.start, row.end));
		}
		return found;
	}
}
