package com.ppm.selat.core.utils

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.GeoPoint
import com.ppm.selat.core.data.source.remote.response.*
import com.ppm.selat.core.domain.model.*

class DataMappingException(message: String) : IllegalArgumentException(message)

fun documentSnapshotToCar(data: DocumentSnapshot): Car {
    val geoPoint = data.getGeoPoint("latlng")
        ?: throw DataMappingException("Required field 'latlng' is missing or invalid")
    return mapCarData(data.id, data.data.orEmpty(), geoPoint.latitude to geoPoint.longitude)
}

fun mapCarData(id: String, fields: Map<String, Any?>, coordinates: Pair<Double, Double>): Car {
    val photo = fields.requiredMap("photo")
    val spec = fields.requiredMap("spec")
    val latitude = coordinates.first
    val longitude = coordinates.second
    if (!latitude.isFinite() || latitude !in -90.0..90.0 ||
        !longitude.isFinite() || longitude !in -180.0..180.0
    ) throw DataMappingException("Field 'latlng' contains invalid coordinates")

    val price = fields.requiredInt("price")
    val available = fields.requiredInt("available")
    if (price < 0) throw DataMappingException("Field 'price' cannot be negative")
    if (available < 0) throw DataMappingException("Field 'available' cannot be negative")

    return Car(
        id = id,
        location = fields.requiredString("location"),
        carImage = CarImage(photo.requiredString("primary_photo"), photo.requiredString("side_photo")),
        carManufacturer = fields.requiredString("manufacturer"),
        carBrand = fields.requiredString("brand"),
        typeCar = fields.requiredString("type"),
        price = price,
        rating = fields.requiredDouble("rating"),
        yearProduction = fields.requiredInt("year_prod"),
        available = available,
        spec = Spec(spec.requiredString("a"), spec.requiredString("b"), spec.requiredString("c")),
        latLng = listOf(latitude, longitude),
    )
}

private fun Map<String, Any?>.requiredString(field: String): String =
    (this[field] as? String)?.takeIf(String::isNotBlank)
        ?: throw DataMappingException("Required field '$field' is missing or invalid")

private fun Map<String, Any?>.requiredMap(field: String): Map<String, Any?> {
    val value = this[field] as? Map<*, *>
        ?: throw DataMappingException("Required field '$field' is missing or invalid")
    return value.entries.associate { (key, item) ->
        (key as? String ?: throw DataMappingException("Field '$field' contains an invalid key")) to item
    }
}

private fun Map<String, Any?>.requiredInt(field: String): Int {
    val value = this[field]
    val parsed = when (value) {
        is Int -> value
        is Long -> value.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
        is Short -> value.toInt()
        is Byte -> value.toInt()
        is Double -> value.takeIf { it.isFinite() && it % 1.0 == 0.0 && it in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble() }?.toInt()
        is Float -> value.takeIf { it.isFinite() && it % 1f == 0f && it in Int.MIN_VALUE.toFloat()..Int.MAX_VALUE.toFloat() }?.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }
    return parsed ?: throw DataMappingException("Required numeric field '$field' is missing or invalid")
}

private fun Map<String, Any?>.requiredDouble(field: String): Double {
    val value = this[field]
    val parsed = when (value) {
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull()
        else -> null
    }
    return parsed?.takeIf(Double::isFinite)
        ?: throw DataMappingException("Required numeric field '$field' is missing or invalid")
}

fun convertGeoPointToListDouble(geoPoint: GeoPoint): List<Double> =
    listOf(geoPoint.latitude, geoPoint.longitude)

fun documentSnapshotToDataTypePay(data: DocumentSnapshot): DataTypePay {
    val fields = data.data.orEmpty()
    return DataTypePay(
        id = data.id,
        number = fields["number"] as? String ?: throw DataMappingException("Invalid payment number"),
        type = fields["type"] as? String ?: throw DataMappingException("Invalid payment type"),
        value = fields["value"].asInt("value"),
        name = fields["name"] as? String ?: throw DataMappingException("Invalid payment name")
    )
}

private fun Any?.asInt(field: String): Int = when (this) {
    is Int -> this
    is Long -> takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
    is String -> toIntOrNull()
    else -> null
} ?: throw DataMappingException("Required numeric field '$field' is missing or invalid")

fun convertToListOrderData(doc: DocumentSnapshot): List<OrderData> {
    val raw = doc.data ?: return emptyList()
    return raw.map { (key, value) ->
        val order = (value as? Map<*, *>)?.entries?.associate { entry ->
            val name = entry.key as? String ?: throw DataMappingException("Invalid order field in '$key'")
            name to entry.value
        } ?: throw DataMappingException("Invalid order '$key'")
        fun requiredString(field: String) = order[field] as? String
            ?: throw DataMappingException("Required order field '$field' is invalid")
        OrderData(
            id = requiredString("id"), idCar = requiredString("carId"),
            brand = requiredString("brand"), manufacturer = requiredString("manufacturer"),
            dateOrder = requiredString("dateOrder"), paymentTypeName = requiredString("paymentTypeName"),
            price = order["price"].asInt("price"), rentDays = order["rentDays"].asInt("rentDays"),
            paymentNumber = requiredString("paymentNumber")
        )
    }
}

/// DATA MAPPING REGION

object DataMapper {
    fun mapProvinceResponseToDomain(input: List<ProvinceResponse>) : List<Province> {
        return input.map {
            Province(
                name = it.name,
                id = it.id,
            )
        }
    }

    fun mapRegencyResponseToDomain(input: List<RegencyResponse>) : List<Regency>{
        return input.map {
            Regency(
                id = it.id,
                provinceId = it.id.substringBeforeLast('.'),
                name = it.name
            )
        }
    }

    fun mapDistrictResponseToDomain(input: List<DistrictResponse>) : List<District> {
        return input.map {
            District(
                id = it.id,
                regencyId = it.id.substringBeforeLast('.'),
                name = it.name
            )
        }
    }

    fun mapVillageResponseToDomain(input: List<VillageResponse>) : List<Village> {
        return input.map {
            Village(
                id = it.id,
                districtId = it.id.substringBeforeLast('.'),
                name = it.name
            )
        }
    }
}
