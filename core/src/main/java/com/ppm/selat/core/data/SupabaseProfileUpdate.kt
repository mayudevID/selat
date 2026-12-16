package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.ProfileUpdate
import com.ppm.selat.core.domain.model.BirthInformation

internal fun profilePatchColumns(update: ProfileUpdate): Map<String, String> {
    val fullName = update.fullName.trim()
    val phone = update.phone.trim()
    require(fullName.isNotEmpty()) { "Nama lengkap wajib diisi." }
    require(phone.isNotEmpty()) { "Nomor telepon wajib diisi." }
    return linkedMapOf("full_name" to fullName, "phone" to phone)
}

internal fun birthInformationPatch(information: BirthInformation): Map<String, String> = linkedMapOf(
    "birth_place" to information.birthPlace.trim(),
    "birth_date" to information.toDatabaseDate(),
)
