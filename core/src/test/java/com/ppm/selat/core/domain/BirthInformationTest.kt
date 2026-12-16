package com.ppm.selat.core.domain

import com.ppm.selat.core.data.birthInformationPatch
import com.ppm.selat.core.data.firebaseBirthInformationValue
import com.ppm.selat.core.domain.model.BirthInformation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

class BirthInformationTest {
    @Test fun `display date follows Indonesian locale without changing ISO database value`() {
        val value = BirthInformation("Bandung", LocalDate.of(2000, 2, 29))
        assertEquals("2000-02-29", value.toDatabaseDate())
        assertEquals("Bandung, 29 Februari 2000", value.display(Locale.forLanguageTag("id-ID")))
    }

    @Test fun `display date follows English locale without changing ISO database value`() {
        val value = BirthInformation("Bandung", LocalDate.of(2000, 2, 29))
        assertEquals("Bandung, 29 February 2000", value.display(Locale.US))
        assertEquals("2000-02-29", value.toDatabaseDate())
    }

    @Test fun `strict ISO parsing accepts leap day and rejects invalid date`() {
        assertEquals(LocalDate.of(2000, 2, 29), BirthInformation.parseStrict("2000-02-29"))
        assertThrows(java.time.DateTimeException::class.java) { BirthInformation.parseStrict("2001-02-29") }
        assertThrows(java.time.DateTimeException::class.java) { BirthInformation.parseStrict("29 February 2000") }
    }

    @Test fun `birth place is required and future dates are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BirthInformation("  ", LocalDate.of(2000, 1, 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BirthInformation("Jakarta", LocalDate.now().plusDays(1))
        }
    }

    @Test fun `comma in birth place round trips independently from date`() {
        val value = BirthInformation.fromDatabase("Jakarta, Timur", "2000-02-29")!!
        assertEquals("Jakarta, Timur", value.birthPlace)
        assertEquals("2000-02-29", value.toDatabaseDate())
        assertEquals("Jakarta, Timur, 29 Februari 2000", value.display(Locale.forLanguageTag("id-ID")))
    }

    @Test fun `Firebase legacy mapping retains the prior localized pdob string`() {
        val value = BirthInformation("Jakarta, Timur", LocalDate.of(2000, 2, 29))
        assertEquals(
            "Jakarta, Timur, 29 Februari 2000",
            firebaseBirthInformationValue(value, Locale.forLanguageTag("id-ID")),
        )
    }

    @Test fun `missing birth columns map to no birth information`() {
        assertNull(BirthInformation.fromDatabase(null, "2000-02-29"))
        assertNull(BirthInformation.fromDatabase("Jakarta", null))
        assertNull(BirthInformation.fromDatabase(" ", "2000-02-29"))
    }

    @Test fun `birth place and ISO date form one atomic retryable update payload`() {
        val value = BirthInformation("Jakarta, Timur", LocalDate.of(2000, 2, 29))
        val expected = linkedMapOf("birth_place" to "Jakarta, Timur", "birth_date" to "2000-02-29")
        assertEquals(expected, birthInformationPatch(value))
        assertEquals(expected, birthInformationPatch(value))
        assertEquals(2, birthInformationPatch(value).size)
    }
}
