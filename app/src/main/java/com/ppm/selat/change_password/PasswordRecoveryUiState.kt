package com.ppm.selat.change_password

import com.ppm.selat.core.utils.emailPattern

data class PasswordRecoveryUiState(
    val userId: String? = null,
    val email: String? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val requestSent: Boolean = false,
) {
    val hasValidIdentity: Boolean
        get() = !userId.isNullOrBlank() && !email.isNullOrBlank() && emailPattern.matcher(email).matches()

    val canSubmit: Boolean
        get() = hasValidIdentity && !isLoading && !requestSent
}
