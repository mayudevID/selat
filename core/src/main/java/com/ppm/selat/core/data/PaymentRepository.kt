package com.ppm.selat.core.data

import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.data.source.remote.AuthDataSource
import com.ppm.selat.core.data.source.remote.PaymentDataSource
import com.ppm.selat.core.data.source.remote.network.FirebaseResponse
import com.ppm.selat.core.domain.model.DataTypePay
import com.ppm.selat.core.domain.model.OrderData
import com.ppm.selat.core.domain.repository.IPaymentRepository
import com.ppm.selat.core.domain.repository.ICarRepository
import com.ppm.selat.core.utils.convertToListOrderData
import com.ppm.selat.core.utils.documentSnapshotToDataTypePay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

class PaymentRepository(
    private val paymentDataSource: PaymentDataSource,
    private val authDataSource: AuthDataSource,
    private val carRepository: ICarRepository,
) :
    IPaymentRepository {
    override fun addOrder(orderData: OrderData): Flow<Resource<OrderData>> = flow {
        emit(Resource.Loading())
        when (val availability = carRepository.getAvailableCar(orderData.idCar).first()) {
            is Resource.Success -> {
                if ((availability.data ?: 0) <= 0) {
                    emit(Resource.Error("EMPTY"))
                } else {
                    when (val result = paymentDataSource.addOrder(orderData, authDataSource.getUidUser()).first()) {
                        is FirebaseResponse.Success -> emit(Resource.Success(orderData))
                        is FirebaseResponse.Error -> emit(Resource.Error(result.errorMessage))
                        is FirebaseResponse.Empty -> emit(Resource.Error("Operasi pembayaran tidak menghasilkan respons"))
                    }
                }
            }
            is Resource.Error -> emit(
                Resource.Error(availability.message ?: "Ketersediaan tidak dapat diperiksa", error = availability.error)
            )
            is Resource.Loading -> emit(Resource.Error("Ketersediaan tidak dapat diperiksa"))
        }
    }

    override fun getHistoryPayment(): Flow<Resource<List<OrderData>>> {
        return flow{
            emit(Resource.Loading())
            val doc = paymentDataSource.getHistoryPayment(authDataSource.getUidUser())
            when (val result = doc.first()) {
                is FirebaseResponse.Success -> {
                    val docSnapshot = result.data
                    emit(Resource.Success(convertToListOrderData(docSnapshot)))
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(result.errorMessage))

                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

    override fun getListPaymentMethod(): Flow<Resource<List<DataTypePay>>> {
        return flow {
            emit(Resource.Loading())
            val response = paymentDataSource.getListPaymentMethod(authDataSource.getUidUser())
            when (val result = response.first()) {
                is FirebaseResponse.Success -> {
                    val dataNew = arrayListOf<DataTypePay>()
                    result.data.documents.map {
                        dataNew.add(documentSnapshotToDataTypePay(it))
                    }
                    emit(Resource.Success(dataNew))
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(result.errorMessage))
                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

    override fun savePaymentMethod(dataTypePay: DataTypePay): Flow<Resource<Boolean>> {
        return flow {
            emit(Resource.Loading())
            val response = paymentDataSource.savePaymentMethod(authDataSource.getUidUser(), dataTypePay)
            when (val result = response.first()) {
                is FirebaseResponse.Success -> {
                    emit(Resource.Success(true))
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(result.errorMessage))
                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

    override fun deletePaymentMethod(dataTypePay: DataTypePay): Flow<Resource<Boolean>> {
        return flow {
            emit(Resource.Loading())
            val response = paymentDataSource.deletePaymentMethod(authDataSource.getUidUser(), dataTypePay)
            when (val result = response.first()) {
                is FirebaseResponse.Success -> {
                    emit(Resource.Success(true))
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(result.errorMessage))
                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

}
