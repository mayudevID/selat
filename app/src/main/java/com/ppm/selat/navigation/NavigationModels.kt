package com.ppm.selat.navigation

import android.os.Parcelable
import android.content.Intent
import android.os.Build
import com.ppm.selat.core.domain.model.Car
import com.ppm.selat.core.domain.model.CarImage
import com.ppm.selat.core.domain.model.OrderData
import com.ppm.selat.core.domain.model.Spec
import kotlinx.parcelize.Parcelize

/** Android-only models used when legacy screens pass a complete object in an Intent. */
@Parcelize
data class CarNavigationData(
    val id: String,
    val latLng: ArrayList<Double>,
    val carImage: CarImageNavigationData,
    val carManufacturer: String,
    val carBrand: String,
    val typeCar: String,
    val price: Int,
    val spec: SpecNavigationData,
    val rating: Double,
    val yearProduction: Int,
    val available: Int,
    val location: String,
) : Parcelable {
    fun toDomain() = Car(
        id, latLng, carImage.toDomain(), carManufacturer, carBrand, typeCar,
        price, spec.toDomain(), rating, yearProduction, available, location
    )
}

@Parcelize
data class CarImageNavigationData(val primaryPhoto: String, val sidePhoto: String) : Parcelable {
    fun toDomain() = CarImage(primaryPhoto, sidePhoto)
}

@Parcelize
data class SpecNavigationData(val a: String, val b: String, val c: String) : Parcelable {
    fun toDomain() = Spec(a, b, c)
}

@Parcelize
data class OrderNavigationData(
    val id: String,
    val idCar: String,
    val paymentNumber: String,
    val brand: String,
    val manufacturer: String,
    val rentDays: Int,
    val price: Int,
    val paymentTypeName: String,
    val dateOrder: String,
) : Parcelable {
    fun toDomain() = OrderData(
        id, idCar, paymentNumber, brand, manufacturer, rentDays, price,
        paymentTypeName, dateOrder
    )
}

fun Car.toNavigationData() = CarNavigationData(
    id, ArrayList(latLng), CarImageNavigationData(carImage.primaryPhoto, carImage.sidePhoto),
    carManufacturer, carBrand, typeCar, price,
    SpecNavigationData(spec.a, spec.b, spec.c), rating, yearProduction, available, location
)

fun OrderData.toNavigationData() = OrderNavigationData(
    id, idCar, paymentNumber, brand, manufacturer, rentDays, price, paymentTypeName, dateOrder
)

@Suppress("DEPRECATION")
fun Intent.requireCarData(): Car =
    (if (Build.VERSION.SDK_INT >= 33) getParcelableExtra("CAR_DATA", CarNavigationData::class.java)
    else getParcelableExtra<CarNavigationData>("CAR_DATA"))!!.toDomain()

@Suppress("DEPRECATION")
fun Intent.requireOrderData(): OrderData =
    (if (Build.VERSION.SDK_INT >= 33) getParcelableExtra("ORDER_DATA", OrderNavigationData::class.java)
    else getParcelableExtra<OrderNavigationData>("ORDER_DATA"))!!.toDomain()
