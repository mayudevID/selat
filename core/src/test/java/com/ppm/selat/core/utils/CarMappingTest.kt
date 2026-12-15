package com.ppm.selat.core.utils

import com.ppm.selat.core.utils.DataMappingException
import com.ppm.selat.core.utils.mapCarData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CarMappingTest {
    @Test
    fun priceAndAvailabilityUseTheirOwnFields() {
        val car = mapCarData("car-1", validFields(price = 150_000L, available = 3L), 0.0 to 0.0)

        assertEquals(150_000, car.price)
        assertEquals(3, car.available)
    }

    @Test
    fun zeroAvailabilityIsValid() {
        val car = mapCarData("car-1", validFields(available = 0L), -6.2 to 106.8)

        assertEquals(0, car.available)
    }

    @Test
    fun negativePriceAndAvailabilityAreRejected() {
        assertThrows(DataMappingException::class.java) {
            mapCarData("car-1", validFields(price = -1), 0.0 to 0.0)
        }
        assertThrows(DataMappingException::class.java) {
            mapCarData("car-1", validFields(available = -1), 0.0 to 0.0)
        }
    }

    @Test
    fun missingAndMalformedRequiredNumbersAreReported() {
        assertThrows(DataMappingException::class.java) {
            mapCarData("car-1", validFields().minus("price"), 0.0 to 0.0)
        }
        assertThrows(DataMappingException::class.java) {
            mapCarData("car-1", validFields(price = "not-a-number"), 0.0 to 0.0)
        }
    }

    @Test
    fun nestedPhotoAndSpecificationAreMapped() {
        val car = mapCarData("car-1", validFields(), 1.0 to 2.0)

        assertEquals("front.png", car.carImage.primaryPhoto)
        assertEquals("side.png", car.carImage.sidePhoto)
        assertEquals("Automatic", car.spec.a)
    }

    @Test
    fun invalidCoordinatesAndNestedObjectsAreReported() {
        assertThrows(DataMappingException::class.java) {
            mapCarData("car-1", validFields(), 91.0 to 0.0)
        }
        assertThrows(DataMappingException::class.java) {
            mapCarData("car-1", validFields().plus("photo" to null), 0.0 to 0.0)
        }
    }

    private fun validFields(price: Any = 125_000L, available: Any = 5L) = mapOf<String, Any?>(
        "location" to "Jakarta",
        "photo" to mapOf("primary_photo" to "front.png", "side_photo" to "side.png"),
        "manufacturer" to "Toyota",
        "brand" to "Avanza",
        "type" to "MPV",
        "price" to price,
        "rating" to 4.5,
        "year_prod" to 2024L,
        "available" to available,
        "spec" to mapOf("a" to "Automatic", "b" to "7 seats", "c" to "AC"),
    )
}
