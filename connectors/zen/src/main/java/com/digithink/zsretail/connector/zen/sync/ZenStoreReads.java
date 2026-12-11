package com.digithink.zsretail.connector.zen.sync;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;

import com.digithink.zsretail.connector.zen.ZenConnectorDescriptor;
import com.digithink.zsretail.connector.zen.client.ZenCatalogueSource;
import com.digithink.zsretail.connector.zen.client.ZenReadException;
import com.digithink.zsretail.connector.zen.client.ZenRestClient;
import com.digithink.zsretail.connector.zen.config.ZenProperties;
import com.digithink.zsretail.connector.zen.config.ZenStoreCondition;
import com.digithink.zsretail.connector.zen.dto.ZenBarcodeRow;
import com.digithink.zsretail.connector.zen.dto.ZenCustomerRow;
import com.digithink.zsretail.connector.zen.dto.ZenLocationRow;
import com.digithink.zsretail.connector.zen.dto.ZenStockPointRow;
import com.digithink.zsretail.connector.zen.mapper.ZenMapper;
import com.digithink.zsretail.erp.api.ConditionalOnErpConnector;
import com.digithink.zsretail.erp.api.ErpCategories;
import com.digithink.zsretail.erp.api.ErpRead;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;
import com.digithink.zsretail.erp.api.dto.ErpCustomerDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemBarcodeDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemDTO;
import com.digithink.zsretail.erp.api.dto.ErpLocationDTO;
import com.digithink.zsretail.erp.api.dto.ErpLocationStockDTO;
import com.digithink.zsretail.erp.api.dto.PullOperationResult;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, ZEN own stores (steps Z2 and Z3): what a ZEN own store reads of Business Central, GET only, for the store's
 * jobs, as a ParaFendri store (copied from ParafendriConnector, adapted): the locations (the admin picks the store's
 * own), the store's customer, and the catalogue of the job IMPORT_CATALOGUE: the four levels of itemCategories, the
 * stockPoints rows of the store's reference (3.7.0: stockPointLocationCode of the store's row of locations; blank, the
 * store's own location, General Setup DEFAULT_LOCATION) and the barcodes, translated by
 * {@link ZenMapper} as on the franchise head office (item codes itemNo~variantCode, prices before VAT, VAT, clearance,
 * the three blocked flags; a row in clearance sold at its clearance price, {@link #sellAtClearance}). From a checkpoint, the rows modified at or after it (lastModifiedDateTime ge, as the head
 * office). Each read is handed to the communications log (the address before the read, then the counts and the
 * reasons). Exists only on a ZEN own store ({@link ZenStoreCondition}): the franchise head office reads its catalogue
 * through the catalogue engine ({@link ZenCatalogueSource}), never through these.
 */
@Component
@ConditionalOnErpConnector(ZenConnectorDescriptor.NAME)
@Conditional(ZenStoreCondition.class)
@Log4j2
public class ZenStoreReads {

	/**
	 * What the items part of the job's run hands to the barcodes part that comes next on the same thread (set by
	 * {@link #items}, taken and cleared by {@link #barcodes}).
	 */
	private static final ThreadLocal<ItemsRun> ITEMS_OF_THIS_RUN = new ThreadLocal<>();

	/** One run's items part, for its barcodes part. */
	private static final class ItemsRun {
		/** The item codes read from the checkpoint (their barcodes asked); null when the items were read whole. */
		private List<String> items;
		/** 3.7.0: the reference changed: the barcodes read whole too, and this reference saved once they are read. */
		private String newReference;
	}

	private final ZenRestClient client;
	private final ErpStoreLocation storeLocation;
	private final ZenProperties properties;
	private final ZenMapper mapper;

	@Autowired
	public ZenStoreReads(ZenRestClient client, ErpStoreLocation storeLocation, ZenProperties properties) {
		this(client, storeLocation, properties, new ZenMapper(properties.getDefaultVat()));
	}

	/** With a given mapper: used by the tests. */
	public ZenStoreReads(ZenRestClient client, ErpStoreLocation storeLocation, ZenProperties properties,
			ZenMapper mapper) {
		this.client = client;
		this.storeLocation = storeLocation;
		this.properties = properties;
		this.mapper = mapper;
	}

	/**
	 * The items of the store, the page stockPoints of its reference from the job's checkpoint (filter.updatedAfter,
	 * ERP_SYNC_LAST_ITEM: the newest lastModifiedDateTime of the items it got). A row of the old page (publicPrice, no
	 * unitPrice) fails the read as on the head office ({@link ZenCatalogueSource#NO_UNIT_PRICE}): its price with VAT
	 * would be sold as the price before VAT.
	 * <p>
	 * 3.7.0 (one reference point de stock): the reference is stockPointLocationCode of the store's own row of locations
	 * (DEFAULT_LOCATION; none: a warning, as ParaFendri's), {@link #reference}; blank, or the store not in locations,
	 * or an extension older than 1.0.0.4: the store's own code, as before. When it differs from the reference of the last
	 * successful run (General Setup ERP_SYNC_ITEMS_REFERENCE through {@link ErpStoreLocation#lastItemsReference}; empty:
	 * the store's own code), this run reads every item (the checkpoint ignored) and every barcode, and the new reference
	 * is saved once the barcodes are read ({@link #barcodes}). Items of the old reference that the new one does not
	 * carry stay as they are. The summary and the log name the reference.
	 */
	public List<ErpItemDTO> items(OffsetDateTime since, Consumer<PullOperationResult<?>> report) {
		ITEMS_OF_THIS_RUN.remove();
		String location = storeLocation.defaultLocationCode();
		if (location == null || location.trim().isEmpty()) {
			throw new ErpSyncWarningException("DEFAULT_LOCATION is not configured");
		}
		location = location.trim();
		String reference = reference(location, report);
		String saved = storeLocation.lastItemsReference();
		String lastReference = saved == null || saved.trim().isEmpty() ? location : saved.trim();
		boolean newReference = !reference.equalsIgnoreCase(lastReference);
		OffsetDateTime from = newReference ? null : since;
		String address = client.stockPointsUri(reference, from).toString();
		report.accept(new PullOperationResult<>(null, address, null));
		List<ZenStockPointRow> rows = client.readStockPoints(reference, from);
		if (rows.stream().anyMatch(row -> row.getPublicPrice() != null && row.getUnitPrice() == null)) {
			throw new ZenReadException(properties.getPage().getStockPoints(), ZenCatalogueSource.NO_UNIT_PRICE, null);
		}
		ErpRead<ErpItemDTO> read = mapper.items(reference, rows);
		read.getRows().forEach(ZenStoreReads::sellAtClearance);
		Map<String, Object> summary = summary(read);
		summary.remove("rows");
		summary.put("location", location);
		summary.put("reference", reference);
		summary.put("lastReference", lastReference);
		summary.put("newReference", newReference);
		summary.put("since", from == null ? null : from.toString());
		report.accept(new PullOperationResult<>(read.getRows(), address, summary));
		log.info("ERP connector zen: items of store {} read from the stockPoints of reference {}{}: {} read, {} kept",
				location, reference, newReference ? " (new, was " + lastReference + ": every item and barcode read)"
						: since == null ? " (every item)" : " (from " + since + ")",
				read.getRead(), read.getKept());
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector zen: items of stockPoints ({}): {} read, {} kept, left out {}{}",
					reference, read.getRead(), read.getKept(), read.getLeftOut(),
					read.getNotes().isEmpty() ? "" : ", noted " + read.getNotes());
		}
		ItemsRun run = new ItemsRun();
		// On a run from a checkpoint, the items it got have their barcodes read too (barcodes)
		if (from != null) {
			run.items = read.getRows().stream().map(ErpItemDTO::getCode).collect(Collectors.toList());
		}
		if (newReference) {
			run.newReference = reference;
		}
		if (run.items != null || run.newReference != null) {
			ITEMS_OF_THIS_RUN.set(run);
		}
		return read.getRows();
	}

	/**
	 * 3.7.0: the store's reference point de stock, stockPointLocationCode of its row of locations (GET
	 * locations?$filter=code eq 'X'&amp;$select=...,stockPointLocationCode). Blank: the store's own code (Business Central
	 * answers it itself when nothing is set). The store not in locations: its own code, one WARN. An extension older than
	 * 1.0.0.4 refusing the field (HTTP 400 naming it): its own code, one WARN. Any other failure fails the read.
	 */
	String reference(String location, Consumer<PullOperationResult<?>> report) {
		report.accept(new PullOperationResult<>(null, client.locationReferenceUri(location).toString(), null));
		List<ZenLocationRow> rows;
		try {
			rows = client.readLocationReference(location);
		} catch (ZenReadException e) {
			if (!unknownReferenceField(e)) {
				throw e;
			}
			log.warn("ERP connector zen: locations has no field stockPointLocationCode (extension older than 1.0.0.4):"
					+ " the items of store {} read from its own stockPoints", location);
			return location;
		}
		for (ZenLocationRow row : rows) {
			String code = row.getCode() == null ? "" : row.getCode().trim();
			if (code.equalsIgnoreCase(location)) {
				String reference = row.getStockPointLocationCode() == null ? "" : row.getStockPointLocationCode().trim();
				return reference.isEmpty() ? location : reference;
			}
		}
		log.warn("ERP connector zen: store {} is not in locations (not marked \"magasin ZS Retail\"): its items read"
				+ " from its own stockPoints", location);
		return location;
	}

	/**
	 * Business Central's answer to the field stockPointLocationCode it does not know: HTTP 400 whose body names the field
	 * (the body only: the exception's message holds the address, which names it too).
	 */
	static boolean unknownReferenceField(ZenReadException e) {
		if (!(e.getCause() instanceof HttpStatusCodeException)) {
			return false;
		}
		HttpStatusCodeException cause = (HttpStatusCodeException) e.getCause();
		return cause.getRawStatusCode() == 400
				&& String.valueOf(cause.getResponseBodyAsString()).contains("stockPointLocationCode");
	}

	/**
	 * The barcodes. barCodes is company-wide (no location): every row on a first run (no checkpoint), else the rows
	 * changed since the job's checkpoint ERP_SYNC_LAST_ITEM_BARCODE (lastModifiedDateTime ge), plus every barcode of the
	 * items the items part of this run got from its own checkpoint ({@link #items}, the same thread just before), 20
	 * items per GET: an item added to the store's location later has its barcode read although that row did not change.
	 * A row read twice is kept once. A barcode of an item this store does not have is kept: the import leaves it out.
	 * 3.7.0: when this run's items part found a new reference ({@link #items}), every barcode is read (the checkpoint
	 * ignored, as a first run) and the new reference is saved once the reads succeeded. If the import of these barcodes
	 * fails after that, the next run reads the barcodes from their checkpoint again, not whole: an item new to the store
	 * through the reference whose barcode row is older than that checkpoint gets it only from a full read (empty the
	 * barcodes' checkpoint).
	 */
	public List<ErpItemBarcodeDTO> barcodes(OffsetDateTime since, Consumer<PullOperationResult<?>> report) {
		ItemsRun run = ITEMS_OF_THIS_RUN.get();
		ITEMS_OF_THIS_RUN.remove();
		// 3.7.0: the reference changed in this run's items part: every barcode, as a first run
		String newReference = run == null ? null : run.newReference;
		OffsetDateTime checkpoint = newReference != null ? null : since;
		List<String> runItems = run == null ? null : run.items;
		List<String> asked = checkpoint == null || runItems == null ? Collections.emptyList() : runItems;
		String address = client.barcodesUri(checkpoint).toString();
		report.accept(new PullOperationResult<>(null, address, null));
		List<ZenBarcodeRow> fromCheckpoint = client.readBarcodes(checkpoint);
		List<ZenBarcodeRow> forItems = new ArrayList<>();
		for (int from = 0; from < asked.size(); from += ZenRestClient.ITEMS_PER_BARCODE_READ) {
			forItems.addAll(client.readBarcodesOfItems(
					asked.subList(from, Math.min(from + ZenRestClient.ITEMS_PER_BARCODE_READ, asked.size()))));
		}
		// 3.7.0: the new reference remembered only now, its items imported and its barcodes read: a failure before
		// (items import, barcodes read) leaves the old one, and the next run reads everything again
		if (newReference != null) {
			storeLocation.saveLastItemsReference(newReference);
			log.info("ERP connector zen: items' reference {} saved (ERP_SYNC_ITEMS_REFERENCE)", newReference);
		}
		Map<String, ZenBarcodeRow> rows = new LinkedHashMap<>();
		int twice = 0;
		List<ZenBarcodeRow> all = new ArrayList<>(fromCheckpoint);
		all.addAll(forItems);
		for (ZenBarcodeRow row : all) {
			String key = row.getId() == null || row.getId().trim().isEmpty()
					? "barCode:" + row.getBarCode() + "|" + row.getItemNo() + "|" + row.getVariantCode()
					: row.getId().trim();
			if (rows.putIfAbsent(key, row) != null) {
				twice++;
			}
		}
		ErpRead<ErpItemBarcodeDTO> read = mapper.barcodes(new ArrayList<>(rows.values()));
		Map<String, Object> summary = summary(read);
		summary.remove("rows");
		summary.put("since", checkpoint == null ? null : checkpoint.toString());
		summary.put("newReference", newReference);
		summary.put("readFromCheckpoint", fromCheckpoint.size());
		summary.put("itemsAsked", asked.size());
		summary.put("readForItems", forItems.size());
		summary.put("sameRowTwice", twice);
		report.accept(new PullOperationResult<>(read.getRows(), address, summary));
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector zen: barCodes: {} read, {} kept, left out {}{}", read.getRead(),
					read.getKept(), read.getLeftOut(), read.getNotes().isEmpty() ? "" : ", noted " + read.getNotes());
		}
		return read.getRows();
	}

	/**
	 * The franchise head office's rule of a location's price (StockPointPrice, its copies to the stores): a row in
	 * clearance with a clearance price above 0 sells at that price (both before VAT), the public price kept in publicPrice
	 * (struck through at the till); any other row at its own price, publicPrice null.
	 */
	static void sellAtClearance(ErpItemDTO item) {
		BigDecimal clearancePrice = item.getClearancePrice();
		if (Boolean.TRUE.equals(item.getClearance()) && clearancePrice != null && clearancePrice.signum() > 0) {
			item.setPublicPrice(item.getUnitPrice());
			item.setUnitPrice(clearancePrice);
		}
	}

	/** The run's items forgotten (the tests, between two cases on one thread). */
	static void clearItemsOfThisRun() {
		ITEMS_OF_THIS_RUN.remove();
	}

	/**
	 * One level of the tree: the page itemCategories read whole (no checkpoint), the level kept; the address handed to
	 * the log before the read, so a failed read names it too.
	 */
	public <T> List<T> level(String label, Function<ErpCategories, ErpRead<T>> level,
			Consumer<PullOperationResult<?>> report) {
		String address = client.pageUrl(properties.getPage().getCategories());
		report.accept(new PullOperationResult<>(null, address, null));
		ErpRead<T> read = level.apply(mapper.categories(client.readCategories()));
		report.accept(new PullOperationResult<>(read.getRows(), address, summary(read)));
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector zen: {} of itemCategories: {} read, {} kept, left out {}{}", label,
					read.getRead(), read.getKept(), read.getLeftOut(),
					read.getNotes().isEmpty() ? "" : ", noted " + read.getNotes());
		}
		return read.getRows();
	}

	/**
	 * 3.7.0, step Z8 (stock in all locations, ErpAbility.LOCATION_STOCK): the stock of one store item in every location
	 * of the company, read now from storeStockLevels, never stored, as ParaFendri's (ParafendriConnector.fetchLocationStock).
	 * ZEN's difference: the filter is itemNo and variantCode, cut from the item code by {@link ZenMapper#itemParts}
	 * (no ~: itemNo only). A blank code reads nothing. A failed read throws {@link ZenReadException} (not reached or
	 * refused).
	 */
	public List<ErpLocationStockDTO> locationStock(String itemCode, Consumer<PullOperationResult<?>> report) {
		String wanted = itemCode == null ? "" : itemCode.trim();
		if (wanted.isEmpty()) {
			return Collections.emptyList();
		}
		String address = client.storeStockLevelsUri(wanted).toString();
		report.accept(new PullOperationResult<>(null, address, null));
		ErpRead<ErpLocationStockDTO> read = mapper.storeStockLevels(wanted, client.readStoreStockLevels(wanted));
		report.accept(new PullOperationResult<>(read.getRows(), address, summary(read)));
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector zen: storeStockLevels of {}: {} read, {} kept, left out {}", wanted, read.getRead(),
					read.getKept(), read.getLeftOut());
		}
		return read.getRows();
	}

	/**
	 * Every store of the API, always whole: the core keeps no checkpoint for the locations. None is marked as the
	 * default: the admin picks the store's own on the Emplacements page.
	 */
	public List<ErpLocationDTO> locations(Consumer<PullOperationResult<?>> report) {
		String address = client.locationsUri().toString();
		report.accept(new PullOperationResult<>(null, address, null));
		ErpRead<ErpLocationDTO> read = mapper.locations(client.readLocations());
		report.accept(new PullOperationResult<>(read.getRows(), address, summary(read)));
		if (!read.getLeftOut().isEmpty()) {
			log.warn("ERP connector zen: locations: {} read, {} kept, left out {}", read.getRead(),
					read.getKept(), read.getLeftOut());
		}
		return read.getRows();
	}

	/**
	 * One row only, the account of the store's location (DEFAULT_LOCATION): its customerNo read from its row of locations
	 * ("Client ZS Retail du magasin"; ParaFendri reads it from a stockPoints row), then customers?$filter=number eq 'X';
	 * Business Central refusing that filter, the page read whole and that number kept. Always read (one row). No
	 * DEFAULT_LOCATION or no customerNo: no row, one WARN. The default customer of the till is set by hand, as on a
	 * ParaFendri store.
	 */
	public List<ErpCustomerDTO> customers(Consumer<PullOperationResult<?>> report) {
		String location = storeLocation.defaultLocationCode();
		location = location == null ? "" : location.trim();
		if (location.isEmpty()) {
			log.warn("ERP connector zen: no customer read: DEFAULT_LOCATION is not configured");
			return Collections.emptyList();
		}
		report.accept(new PullOperationResult<>(null, client.locationUri(location).toString(), null));
		String customerNo = client.readCustomerNo(location);
		if (customerNo == null) {
			log.warn("ERP connector zen: no customer read: location {} is not in locations or has no"
					+ " customerNo", location);
			return Collections.emptyList();
		}
		String address = client.customerUri(customerNo).toString();
		report.accept(new PullOperationResult<>(null, address, null));
		List<ZenCustomerRow> rows;
		boolean wholePage = false;
		try {
			rows = client.readCustomer(customerNo);
		} catch (ZenReadException e) {
			if (!notFilterable(e)) {
				throw e;
			}
			wholePage = true;
			address = client.customersUri().toString();
			report.accept(new PullOperationResult<>(null, address, null));
			rows = client.readCustomers();
		}
		ErpRead<ErpCustomerDTO> read = mapper.customer(customerNo, rows);
		Map<String, Object> summary = summary(read);
		summary.put("location", location);
		summary.put("customerNo", customerNo);
		summary.put("wholePage", wholePage);
		report.accept(new PullOperationResult<>(read.getRows(), address, summary));
		if (read.getRows().isEmpty()) {
			log.warn("ERP connector zen: customer {} of location {} not found in customers ({} read)",
					customerNo, location, read.getRead());
		} else if (wholePage) {
			log.warn("ERP connector zen: customers: number is not filterable in BC, the page was read"
					+ " whole ({} rows) for customer {}", read.getRead(), customerNo);
		}
		return read.getRows();
	}

	/** Business Central's answer to a field it cannot filter: HTTP 400 saying "is not filterable". */
	static boolean notFilterable(ZenReadException e) {
		if (!(e.getCause() instanceof HttpStatusCodeException)) {
			return false;
		}
		HttpStatusCodeException cause = (HttpStatusCodeException) e.getCause();
		return cause.getRawStatusCode() == 400 && (String.valueOf(e.getMessage()).contains("is not filterable")
				|| String.valueOf(cause.getResponseBodyAsString()).contains("is not filterable"));
	}

	/** What the communications log shows of one read: the counts, the reasons, the rows kept. */
	static Map<String, Object> summary(ErpRead<?> read) {
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("read", read.getRead());
		summary.put("kept", read.getKept());
		summary.put("leftOut", read.getLeftOut());
		summary.put("notes", read.getNotes());
		summary.put("rows", read.getRows());
		return summary;
	}
}
