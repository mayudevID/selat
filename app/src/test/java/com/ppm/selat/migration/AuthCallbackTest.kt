package com.ppm.selat.migration

import org.junit.Assert.assertEquals
import org.junit.Test

class AuthCallbackTest {
    @Test fun parsesPkceCodeFromQueryAndRecoveryHint() {
        assertEquals(AuthCallback.PkceCode("pkce-code", true), parseAuthCallback("com.ppm.selat://auth-callback?code=pkce-code&type=recovery"))
    }

    @Test fun acceptsInformationalEmailChangeFragmentWithoutTrustingTokens() {
        assertEquals(
            AuthCallback.EmailChangeInformation,
            parseAuthCallback("com.ppm.selat://auth-callback#access_token=untrusted&refresh_token=untrusted&type=email_change"),
        )
    }

    @Test fun recognizesErrorsInQueryAndFragment() {
        assertEquals(AuthCallback.Error("expired"), parseAuthCallback("com.ppm.selat://auth-callback?error=expired"))
        assertEquals(AuthCallback.Error("access_denied"), parseAuthCallback("com.ppm.selat://auth-callback#error=access_denied&type=email_change"))
    }

    @Test fun rejectsWrongOriginPathAndTokenOnlyFragment() {
        assertEquals(AuthCallback.Invalid, parseAuthCallback("https://auth-callback?code=valid"))
        assertEquals(AuthCallback.Invalid, parseAuthCallback("com.ppm.selat://auth-callback/unexpected?code=valid"))
        assertEquals(AuthCallback.Invalid, parseAuthCallback("com.ppm.selat://auth-callback:1234?code=valid"))
        assertEquals(AuthCallback.Invalid, parseAuthCallback("com.ppm.selat://user@auth-callback?code=valid"))
        assertEquals(AuthCallback.Invalid, parseAuthCallback("com.ppm.selat://auth-callback#access_token=untrusted&refresh_token=untrusted"))
    }

    @Test fun rejectsAmbiguousOrOversizedPkceCode() {
        assertEquals(AuthCallback.Invalid, parseAuthCallback("com.ppm.selat://auth-callback?code=one&code=two"))
        assertEquals(AuthCallback.Invalid, parseAuthCallback("com.ppm.selat://auth-callback?code=${"x".repeat(4097)}"))
    }
}
