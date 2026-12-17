package com.ppm.selat.detail_car

import org.junit.Assert.assertEquals
import org.junit.Test

class VehicleSpecificationLabelsTest {
    @Test fun `all supported transmission codes have presentation labels`() {
        mapOf(
            "automatic" to "Otomatis",
            "manual" to "Manual",
            "cvt" to "CVT",
            "other" to "Lainnya",
        ).forEach { (input, expected) ->
            assertEquals(expected, VehicleSpecificationLabels.transmission(input))
        }
    }

    @Test fun `all supported fuel codes have presentation labels`() {
        mapOf(
            "gasoline" to "Bensin",
            "diesel" to "Diesel",
            "hybrid" to "Hibrida",
            "electric" to "Listrik",
            "other" to "Lainnya",
        ).forEach { (input, expected) ->
            assertEquals(expected, VehicleSpecificationLabels.fuelType(input))
        }
    }

    @Test fun `case whitespace and unknown values are handled safely`() {
        assertEquals("CVT", VehicleSpecificationLabels.transmission(" CVT "))
        assertEquals("Bensin", VehicleSpecificationLabels.fuelType(" GASOLINE "))
        assertEquals("Semi-automatic", VehicleSpecificationLabels.transmission("semi-automatic"))
        assertEquals("Hydrogen", VehicleSpecificationLabels.fuelType("hydrogen"))
    }

    @Test fun `missing values remain empty`() {
        listOf(null, "", "  ").forEach { input ->
            assertEquals("", VehicleSpecificationLabels.transmission(input))
            assertEquals("", VehicleSpecificationLabels.fuelType(input))
        }
    }
}
