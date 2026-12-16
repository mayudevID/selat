package com.ppm.selat.edit_profile

import com.ppm.selat.core.domain.model.TypeDataEdit
import com.ppm.selat.core.domain.model.UserData

const val SECURE_EMAIL_CHANGE_PENDING_MESSAGE =
    "Tautan konfirmasi telah dikirim ke alamat email lama dan alamat email baru. Konfirmasikan kedua tautan untuk menyelesaikan perubahan email."

data class EmailChangePresentation(val verifiedEmail: String?, val pendingMessage: String?) {
    companion object {
        fun from(user: UserData) = EmailChangePresentation(
            verifiedEmail = user.email,
            pendingMessage = user.pendingEmail?.takeIf(String::isNotBlank)?.let {
                "Menunggu konfirmasi: $it"
            },
        )
    }
}

fun profileSaveSuccessMessage(editMode: TypeDataEdit, supabaseMode: Boolean): String =
    if (editMode == TypeDataEdit.EMAIL && supabaseMode) SECURE_EMAIL_CHANGE_PENDING_MESSAGE else "Sukses disimpan"
