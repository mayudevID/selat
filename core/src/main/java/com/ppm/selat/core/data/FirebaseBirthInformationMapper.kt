package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.BirthInformation
import java.util.Locale

/** Retains the exact historical Firestore `pdob` display-string contract. */
internal fun firebaseBirthInformationValue(information: BirthInformation, locale: Locale): String =
    "${information.birthPlace}, ${BirthInformation.formatDate(information.birthDate, locale)}"
