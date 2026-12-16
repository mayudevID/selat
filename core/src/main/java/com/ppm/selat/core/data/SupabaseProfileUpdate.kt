package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.ProfileUpdate

internal fun profilePatchColumns(update: ProfileUpdate): Map<String, String> {
    val fullName = update.fullName.trim()
    val phone = update.phone.trim()
    require(fullName.isNotEmpty()) { "Nama lengkap wajib diisi." }
    require(phone.isNotEmpty()) { "Nomor telepon wajib diisi." }
    return linkedMapOf("full_name" to fullName, "phone" to phone)
}
