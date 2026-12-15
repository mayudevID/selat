package com.ppm.selat.core.utils

import android.content.Intent
typealias Manufacturer = com.ppm.selat.core.domain.model.Manufacturer
typealias TypeCar = com.ppm.selat.core.domain.model.TypeCar
typealias TypeDataEdit = com.ppm.selat.core.domain.model.TypeDataEdit

inline fun <reified T : Enum<T>> Intent.putExtra(victim: T): Intent =
    putExtra(T::class.java.name, victim.ordinal)

inline fun <reified T: Enum<T>> Intent.getEnumExtra(): T? =
    getIntExtra(T::class.java.name, -1)
        .takeUnless { it == -1 }
        ?.let { T::class.java.enumConstants?.get(it) }
