package com.ppm.selat.core.di

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.storage.FirebaseStorage
import com.ppm.selat.core.data.source.remote.supabase.SupabaseClientProvider
import com.ppm.selat.core.data.source.remote.supabase.SupabaseClientSettings
import com.ppm.selat.core.data.AuthRepository
import com.ppm.selat.core.BuildConfig
import com.ppm.selat.core.data.SupabaseAuthRepository
import com.ppm.selat.core.data.SupabaseCarCatalogRepository
import com.ppm.selat.core.data.SupabaseCatalogRemoteDataSource
import com.ppm.selat.core.data.CatalogRemoteDataSource
import com.ppm.selat.core.data.CarRepository
import com.ppm.selat.core.data.PaymentRepository
import com.ppm.selat.core.data.RegionRepository
import com.ppm.selat.core.data.source.local.UserLocalDataSource
import com.ppm.selat.core.data.source.remote.*
import com.ppm.selat.core.data.source.remote.network.ApiService
import com.ppm.selat.core.domain.repository.IAuthRepository
import com.ppm.selat.core.domain.repository.ICarRepository
import com.ppm.selat.core.domain.repository.ICarCatalogRepository
import com.ppm.selat.core.domain.repository.IPaymentRepository
import com.ppm.selat.core.domain.repository.IRegionRepository
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit


val databaseModule = module {
    single { androidContext().resources }
    single { androidContext().getSharedPreferences("APP_DATA", Context.MODE_PRIVATE) }
}

val networkModule = module {
    single {
        SupabaseClientProvider.create(
            get<SupabaseClientSettings>(),
            androidContext().getSharedPreferences("SUPABASE_SESSION", Context.MODE_PRIVATE),
        )
    }
    single { FirebaseAuth.getInstance() }
    single {
        FirebaseFirestore.getInstance().also { firestore ->
            firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setPersistenceEnabled(false)
                .build()
        }
    }
    single { FirebaseStorage.getInstance() }
    single {
        OkHttpClient.Builder()
            .connectTimeout(120, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
    }
    single {
        val retrofit = Retrofit.Builder()
            .baseUrl("https://www.emsifa.com/api-wilayah-indonesia/v2/")
            .addConverterFactory(GsonConverterFactory.create())
            .client(get())
            .build()
        retrofit.create(ApiService::class.java)
    }
}

val repositoryModule = module {
    single { UserLocalDataSource(get()) }
    single { AuthDataSource(get()) }
    single { PaymentDataSource(get()) }
    single { CarFirestoreDataSource(get()) }
    single { UserFirestoreDataSource(get()) }
    single { StorageDataSource(get()) }
    single { RegionDataSource(get()) }

    single<IAuthRepository> {
        if (BuildConfig.SUPABASE_AUTH_ENABLED) {
            SupabaseAuthRepository(get(), androidContext())
        } else {
            AuthRepository(get(), get(), get(), get(), get())
        }
    }

    single<ICarRepository> {
        CarRepository(
            get(),
        )
    }

    if (BuildConfig.SUPABASE_AUTH_ENABLED) {
        single<CatalogRemoteDataSource> { SupabaseCatalogRemoteDataSource(get()) }
        single<ICarCatalogRepository> { SupabaseCarCatalogRepository(get()) }
        single { com.ppm.selat.core.data.SupabaseBookingRpcTransport(get(), get(), get()) }
        single<com.ppm.selat.core.data.BookingRpcTransport> { get<com.ppm.selat.core.data.SupabaseBookingRpcTransport>() }
        single<com.ppm.selat.core.data.PaymentEdgeTransport> { get<com.ppm.selat.core.data.SupabaseBookingRpcTransport>() }
        single<com.ppm.selat.core.domain.repository.ISandboxPaymentRepository> {
            com.ppm.selat.core.data.SupabaseSandboxPaymentRepository(get())
        }
        single<com.ppm.selat.core.domain.repository.IBookingRepository> {
            com.ppm.selat.core.data.SupabaseBookingRepository(get())
        }
    }

    single<IPaymentRepository> {
        PaymentRepository(
            get(),
            get(),
            get(),
        )
    }

    single<IRegionRepository> {
        RegionRepository(
            get()
        )
    }
}
