package com.digithink.zsretail.connector.zen.config;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import com.digithink.zsretail.erp.api.ErpConnectors;

/**
 * 3.7.0, ZEN own stores (step Z1): a bean of the franchise head office only, whose catalogue only comes from the ERP
 * ({@link ErpConnectors#isErpCatalogueOnlyHeadOffice}): the catalogue engine's source and settings, the supply invoices
 * and their General setup check. A ZEN own store (a store on the ERP) never has them: the supply invoices need the
 * head office's catalogue (ErpInvoiceStart), which a store has not.
 */
public class ZenHeadOfficeCondition implements Condition {

	@Override
	public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
		return ErpConnectors.isErpCatalogueOnlyHeadOffice(context.getEnvironment());
	}
}
