package com.digithink.zsretail.core.config;

import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.erp.api.ErpAbilities;

/**
 * Configuration step C1: one INFO line once the application is up, saying what this installation is and where it runs
 * (type, database, each owner, where the sales go, the ERP connector in effect, the NAV address when that connector
 * is on, the outside file when one was loaded). Never a password or a key.
 */
@Component
public class InstallationSummary {

	private static final Logger log = LoggerFactory.getLogger(InstallationSummary.class);
	private static final Pattern DATABASE_NAME = Pattern.compile("databaseName=([^;]+)", Pattern.CASE_INSENSITIVE);

	@Autowired
	private Environment environment;

	@EventListener(ApplicationReadyEvent.class)
	public void logSummary() {
		log.info(summary(environment, NodeOwnership.resolve(environment)));
	}

	static String summary(Environment env, NodeOwnership ownership) {
		StringJoiner line = new StringJoiner(", ", "Installation: ", "");
		line.add("type " + ownership.getNodeType());
		line.add("database " + databaseName(env.getProperty("spring.datasource.url")));
		for (DataDomain domain : DataDomain.ownershipDomains()) {
			if (domain != DataDomain.PAYMENT_METHODS && domain != DataDomain.SELLERS && domain != DataDomain.USERS) {
				line.add(domain.name().toLowerCase() + " " + ownership.ownerOf(domain));
			}
		}
		if (ownership.ownerOf(DataDomain.PAYMENT_METHODS) != DataOwner.LOCAL) {
			line.add("payment methods " + ownership.ownerOf(DataDomain.PAYMENT_METHODS)); // 3.12.0: LOCAL says nothing
		}
		if (ownership.ownerOf(DataDomain.SELLERS) != DataOwner.LOCAL) {
			line.add("sellers " + ownership.ownerOf(DataDomain.SELLERS)); // 3.12.0: the same
		}
		if (ownership.ownerOf(DataDomain.USERS) != DataOwner.LOCAL) {
			line.add("users " + ownership.ownerOf(DataDomain.USERS)); // 3.13.0: the same
		}
		line.add("sales to " + (ownership.getSalesUpstreams().isEmpty() ? "nowhere" : ownership.getSalesUpstreams()));
		if (ownership.isErpCatalogueOnly()) {
			line.add("only the catalogue from the ERP (customers and supply kept here)");
		}
		if (NodeOwnership.isHeadOfficeWithoutStockSet(env)) {
			line.add("head office stock off");
		}
		if (NodeOwnership.isSupplyFromErpSourceSet(env)) {
			line.add("supply invoices from the ERP");
		}
		if (NodeOwnership.isRfidSet(env)) {
			line.add("RFID on");
		}
		if (NodeOwnership.isWarrantySet(env)) {
			line.add("warranties on"); // 3.3.0: off says nothing, so the line stays as before
		}
		if (NodeOwnership.isStoreOrdersEnabledSet(env)) {
			line.add("store orders on"); // 3.3.0: off says nothing
		}
		if (NodeOwnership.isTransferReceptionSet(env)) {
			line.add("transfer reception on"); // 3.6.0: off says nothing
		}
		if (NodeOwnership.isLocationStockSet(env)) {
			line.add("stock by location on"); // 3.6.0: off says nothing
		}
		if (NodeOwnership.isEventLogSet(env)) {
			line.add("event log on"); // 3.4.0: off says nothing
		}
		if (NodeOwnership.isCommunicationSet(env)) {
			line.add("communication on"); // 3.3.0: off says nothing, so the line stays as in 3.2.0
		}
		if (NodeOwnership.isConventionSet(env)) {
			line.add("conventions on"); // 3.6.0: off says nothing
		}
		if (NodeOwnership.isItemDiscountSet(env)) {
			line.add("discounts per item on"); // 3.12.0: off says nothing
		}
		if (NodeOwnership.isPaymentMethodSet(env)) {
			line.add("payment methods of the stores on"); // 3.12.0: off says nothing
		}
		if (NodeOwnership.isHeadOfficeSellersSet(env)) {
			line.add("sellers of the stores on"); // 3.12.0: off says nothing
		}
		if (NodeOwnership.isHeadOfficeUsersSet(env)) {
			line.add("users of the stores on"); // 3.13.0: off says nothing
		}
		if (NodeOwnership.isStoreSettingsSet(env)) {
			line.add("settings of the stores on"); // 3.12.0: off says nothing
		}
		if (NodeOwnership.isCompanyInfoSet(env)) {
			line.add("company information of the stores on"); // 3.13.0: off says nothing
		}
		if (NodeOwnership.isStoreJobsSet(env)) {
			line.add("ERP jobs of the stores on"); // 3.14.0: off says nothing
		}
		if (NodeOwnership.isPromotionNewOffersSet(env)) {
			line.add("new promotion offers on"); // 3.12.0: off says nothing
		}
		line.add("ERP connector " + ErpAbilities.connectorInEffect(env));
		String address = ErpConnectorEnvironmentPostProcessor.summaryAddress(env);
		if (address != null) {
			line.add(address);
		}
		String outsideFile = env.getProperty(MachineFileEnvironmentPostProcessor.LOADED_KEY);
		line.add(outsideFile == null ? "no outside file" : "outside file " + outsideFile);
		return line.toString();
	}

	/** The databaseName of a SQL Server JDBC URL; the URL without its parameters when it names none. */
	static String databaseName(String url) {
		if (url == null || url.trim().isEmpty()) {
			return "(none)";
		}
		Matcher matcher = DATABASE_NAME.matcher(url);
		return matcher.find() ? matcher.group(1).trim() : url.split(";")[0];
	}
}
