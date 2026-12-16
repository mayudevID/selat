package com.ppm.selat.core.domain.model

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Birth date and place as independent domain values; never serialize the display label. */
data class BirthInformation(val birthPlace: String, val birthDate: LocalDate) {
    init {
        require(birthPlace.isNotBlank()) { "Mohon isi nama tempat lahir." }
        require(!birthDate.isAfter(LocalDate.now())) { "Tanggal lahir tidak boleh berada di masa depan." }
    }

    fun toDatabaseDate(): String = birthDate.toString()

    fun display(locale: Locale): String = "$birthPlace, ${formatDate(birthDate, locale)}"

    companion object {
        private fun displayFormatter(locale: Locale) =
            DateTimeFormatter.ofPattern("dd MMMM uuuu", locale).withResolverStyle(ResolverStyle.STRICT)

        fun formatDate(date: LocalDate, locale: Locale): String = date.format(displayFormatter(locale))

        fun fromDatabase(birthPlace: String?, isoDate: String?): BirthInformation? {
            if (birthPlace.isNullOrBlank() || isoDate.isNullOrBlank()) return null
            return BirthInformation(birthPlace, LocalDate.parse(isoDate, DateTimeFormatter.ISO_LOCAL_DATE))
        }

        fun parseStrict(isoDate: String): LocalDate =
            LocalDate.parse(isoDate, DateTimeFormatter.ISO_LOCAL_DATE)
    }
}
