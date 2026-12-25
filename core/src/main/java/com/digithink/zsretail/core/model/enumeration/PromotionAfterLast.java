package com.digithink.zsretail.core.model.enumeration;

/**
 * 3.12.0, topic 3: what a progressive promotion gives to the pieces past its last step (Promotion.progressiveAfterLast).
 */
public enum PromotionAfterLast {
	/** The next piece is a first piece again: with the steps 2:10, 3:30, the 4th piece has nothing and the 5th 10 %. */
	NEW_CYCLE,
	/** Every further piece has the last step's percentage. */
	KEEP_LAST
}
