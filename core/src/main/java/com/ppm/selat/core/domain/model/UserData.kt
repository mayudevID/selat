package com.ppm.selat.core.domain.model

data class UserData(
    val id: String? = null,
    val name: String? = null,
    val placeDateOfBirth: String? = null,
    val email: String? = null,
    val job: String? = null,
    val address: String? = null,
    val photoUrl: String? = null,
    val phone: String? = null,
    val pendingEmail: String? = null,
    val birthInformation: BirthInformation? = null,
)

/** Profile fields edited together from the account migration shell. */
data class ProfileUpdate(
    val fullName: String,
    val phone: String,
)
