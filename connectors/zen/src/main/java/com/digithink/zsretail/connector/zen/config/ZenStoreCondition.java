package com.digithink.zsretail.connector.zen.config;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import com.digithink.zsretail.erp.api.ErpConnectors;

/**
 * 3.7.0, ZEN own stores (step Z2): a bean of a ZEN own store only, a store whose catalogue, customers and supply come
 * from the ERP ({@link ErpConnectors#isErpStore}): the store's reads of the job IMPORT_CATALOGUE, its locations and its
 * customer. The franchise head office never has them: its catalogue is read by the catalogue engine.
 */
public class ZenStoreCondition implements Condition {

	@Override
	public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
		return ErpConnectors.isErpStore(context.getEnvironment());
	}
}
