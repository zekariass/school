package com.nemaz.school.identity.application;

import com.nemaz.school.identity.application.MfaService.IssuedChallenge;
import com.nemaz.school.identity.application.TokenService.TokenPair;

/** What a correct first factor leads to: tokens, or (U-51) a second-factor challenge for an account that has one. */
public sealed interface SignInResult {

	record Tokens(TokenPair tokens) implements SignInResult {
	}

	record SecondFactorNeeded(IssuedChallenge challenge) implements SignInResult {
	}

}
