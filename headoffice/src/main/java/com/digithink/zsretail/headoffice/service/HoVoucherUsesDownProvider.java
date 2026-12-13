package com.digithink.zsretail.headoffice.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.VoucherUseCopyDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.7.0, exchange step 3, part 3f: the head office side of the copies down VOUCHER_USES. A record per use of a voucher
 * CONFIRMED by another store than the issuing store, its code {@code USE:<id>}, addressed to the issuing store alone
 * (HoVoucherUseConfirmer records the change when it confirms). A confirmed use never changes, so a record is sent once
 * per store cursor; a code that is not such a use for the asking store is answered as removed (the store ignores it).
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoVoucherUsesDownProvider implements DownDomainProvider {

	static final ObjectMapper COPY_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

	private static final String PREFIX = "USE:";

	private final HoVoucherUseRepository uses;

	public HoVoucherUsesDownProvider(HoVoucherUseRepository uses) {
		this.uses = uses;
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.VOUCHER_USES;
	}

	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		List<Long> ids = new ArrayList<>();
		for (String code : codes) {
			Long id = idOf(code);
			if (id != null) {
				ids.add(id);
			}
		}
		Map<String, JsonNode> copies = new LinkedHashMap<>();
		if (ids.isEmpty() || store == null || store.getId() == null) {
			return copies;
		}
		for (HoVoucherUse use : uses.findConfirmedElsewhere(ids, store.getId())) {
			copies.put(HoVoucherUseConfirmer.code(use), COPY_MAPPER.valueToTree(copy(use)));
		}
		return copies;
	}

	@Override
	public Map<String, StoreTargets> currentTargets() {
		Map<String, StoreTargets> targets = new LinkedHashMap<>();
		for (Object[] row : uses.findAllConfirmedElsewhere()) {
			targets.put(PREFIX + row[0], StoreTargets.of(Collections.singleton((Long) row[1])));
		}
		return targets;
	}

	static VoucherUseCopyDTO copy(HoVoucherUse use) {
		VoucherUseCopyDTO copy = new VoucherUseCopyDTO();
		copy.setCode(HoVoucherUseConfirmer.code(use));
		copy.setVoucherNumber(use.getVoucher().getVoucherNumber());
		copy.setStoreCode(use.getStore().getCode());
		copy.setStoreName(use.getStore().getName());
		copy.setSalesNumber(use.getSalesNumber());
		copy.setAmount(use.getAmount());
		copy.setUsedAt(use.getHeldAt());
		copy.setConfirmedAt(use.getConfirmedAt());
		return copy;
	}

	static Long idOf(String code) {
		if (code == null || !code.startsWith(PREFIX)) {
			return null;
		}
		try {
			return Long.valueOf(code.substring(PREFIX.length()).trim());
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
