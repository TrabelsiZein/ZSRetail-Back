package com.digithink.zsretail.core.link;

/**
 * 3.7.0, exchange step 3, part 3a (docs/roadmap/exchange.md): the store's "accepts the vouchers of the other stores"
 * switch, seen from core (GET /config's foreignVouchersEnabled). Set per store on the head office Stores page
 * (ho_store.foreign_vouchers), received with each heartbeat answer and saved. One bean on a store linked to a head
 * office (store.holink.service.ForeignVouchers); none elsewhere: never takes part. Independent of
 * {@link ForeignReturnsSwitch}.
 */
public interface ForeignVouchersSwitch {

	/**
	 * True while the store takes part in the vouchers between stores: its new vouchers are numbered with its store code
	 * (part 3b); the vouchers of the other stores taking part are accepted from parts 3c to 3f.
	 */
	boolean on();
}
