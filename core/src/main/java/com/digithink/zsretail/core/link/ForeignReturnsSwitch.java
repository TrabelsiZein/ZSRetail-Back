package com.digithink.zsretail.core.link;

/**
 * 3.7.0, exchange step 2, part 2a (docs/roadmap/exchange.md): the store's "takes part in the exchanges between stores"
 * switch, seen from core (GET /config's foreignReturnsEnabled). Set per store on the head office Stores page
 * (ho_store.foreign_returns), received with each heartbeat answer and saved. One bean on a store linked to a head office
 * (store.holink.service.ForeignReturns); none elsewhere: never takes part.
 */
public interface ForeignReturnsSwitch {

	/** True while the store takes part: it accepts the tickets of the other stores taking part and protects its own. */
	boolean on();
}
