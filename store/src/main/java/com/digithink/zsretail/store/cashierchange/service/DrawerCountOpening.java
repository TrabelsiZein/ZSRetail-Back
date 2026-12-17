package com.digithink.zsretail.store.cashierchange.service;

import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.store.cashierchange.dto.DrawerTakeRequest;
import com.digithink.zsretail.store.draweropening.DrawerOpening;
import com.digithink.zsretail.store.draweropening.DrawerOpeningSlip;

/**
 * 3.9.0, "passation de caisse" step 6 (docs/modules/cashier-change.md, drawer-opening.md): "Ouvrir le tiroir" in the count due
 * by the next cashier. The drawer is not theirs yet and the screen may be another's, so the button of who holds the
 * session (DrawerOpeningAPI) would refuse them, or write the event in the name of the cashier who is absent. They send
 * the identification of their take: checked as the take is, with its block ({@link DrawerTaking#identify}); then the count
 * must be due from them ({@link DrawerHolders#countDueFrom}); then the event, in their name, and the slip. The drawer does
 * not change hands.
 */
@Service
public class DrawerCountOpening {

	private final DrawerTaking taking;
	private final DrawerHolders holders;
	private final DrawerOpening opening;

	public DrawerCountOpening(DrawerTaking taking, DrawerHolders holders, DrawerOpening opening) {
		this.taking = taking;
		this.holders = holders;
		this.opening = opening;
	}

	/**
	 * @param request the body of the take; its count is not looked at
	 * @param screenUser the user of the call's token
	 * @throws com.digithink.zsretail.store.posmachine.DrawerRuleException 409: a rule of the drawer or of the button
	 * @throws com.digithink.zsretail.store.posaccess.PosAccessRefusal its own status: the body, the block, who comes
	 */
	public DrawerOpeningSlip open(DrawerTakeRequest request, UserAccount screenUser, String address) {
		holders.requireOn();
		opening.requireOn();
		DrawerTaking.Comer comer = taking.identify(request, address);
		UserAccount before = holders.countDueFrom(comer.getCashier(), comer.getMachine(), request.getSessionId(),
				request.getHolderId(), new GivenCount(screenUser, null, false, request.isHolderAbsent()));
		return opening.openForCount(comer.getSession(), comer.getCashier(), before, address);
	}
}
