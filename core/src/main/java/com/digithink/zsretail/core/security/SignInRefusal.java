package com.digithink.zsretail.core.security;

/**
 * 3.12.0: why a token is no longer accepted, said with the 401 ({@code {"error", "code"}}): the login page shows the text of
 * serverErrors.&lt;code&gt;. A page of before does not know the codes and shows "error" as it is, so it is in three languages.
 */
public enum SignInRefusal {

	/** Not signed by this installation: the sign-ins of before the update, a token of another installation. */
	SIGN_IN_AGAIN("Connectez-vous à nouveau.", "Please sign in again.", "يرجى تسجيل الدخول من جديد."),

	/** Nothing done for signin.hours. */
	SIGN_IN_EXPIRED("Votre connexion a expiré : connectez-vous à nouveau.", "Your sign-in has expired: sign in again.",
			"انتهت مدة الدخول: سجّل الدخول من جديد."),

	/** The account was switched off, deleted or renamed. */
	SIGN_IN_USER_OFF("Ce compte n'est plus actif.", "This account is no longer active.", "هذا الحساب لم يعد نشطًا."),

	/** The password was changed since. */
	SIGN_IN_PASSWORD_CHANGED("Le mot de passe a été changé : connectez-vous à nouveau.",
			"The password was changed: sign in again.", "تم تغيير كلمة المرور: سجّل الدخول من جديد.");

	private final String text;

	SignInRefusal(String french, String english, String arabic) {
		this.text = french + " / " + english + " / " + arabic;
	}

	public String getText() {
		return text;
	}
}
