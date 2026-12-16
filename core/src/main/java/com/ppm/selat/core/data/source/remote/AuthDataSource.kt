package com.ppm.selat.core.data.source.remote

import com.google.firebase.FirebaseException
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.ppm.selat.core.data.source.remote.network.FirebaseResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await


class AuthDataSource (private val firebaseAuth: FirebaseAuth){
    private val mutableUserId = MutableStateFlow(firebaseAuth.currentUser?.uid)
    val userId: StateFlow<String?> = mutableUserId.asStateFlow()
    private val authListener = FirebaseAuth.AuthStateListener { auth ->
        mutableUserId.value = auth.currentUser?.uid
    }

    init { firebaseAuth.addAuthStateListener(authListener) }
    private fun userMessage(errorCode: String): String = when {
        errorCode.contains("INVALID_EMAIL", ignoreCase = true) -> "Format email tidak valid."
        errorCode.contains("EMAIL_ALREADY_IN_USE", ignoreCase = true) -> "Email sudah terdaftar."
        errorCode.contains("WEAK_PASSWORD", ignoreCase = true) -> "Password belum memenuhi persyaratan."
        errorCode.contains("WRONG_PASSWORD", ignoreCase = true) ||
            errorCode.contains("USER_NOT_FOUND", ignoreCase = true) ||
            errorCode.contains("INVALID_CREDENTIAL", ignoreCase = true) -> "Email atau password tidak sesuai."
        errorCode.contains("TOO_MANY_REQUESTS", ignoreCase = true) -> "Terlalu banyak percobaan. Coba lagi nanti."
        errorCode.contains("NETWORK_REQUEST_FAILED", ignoreCase = true) -> "Periksa koneksi internet Anda."
        else -> "Autentikasi gagal. Silakan coba lagi."
    }

    suspend fun loginToFirebase(email: String, password: String): Flow<FirebaseResponse<AuthResult>> {
        return flow {
            try {
                val authResult = firebaseAuth.signInWithEmailAndPassword(email, password).await()
                emit(FirebaseResponse.Success(authResult))
            } catch (e: FirebaseAuthException) {
                emit(FirebaseResponse.Error(userMessage(e.errorCode)))
            } catch (e: FirebaseException) {
                emit(FirebaseResponse.Error("Autentikasi gagal. Silakan coba lagi."))
            }
        }
    }

    suspend fun registerToFirebase(email: String, password: String) : Flow<FirebaseResponse<AuthResult>> {
        return flow {
            try {
                val authResult = firebaseAuth.createUserWithEmailAndPassword(email, password).await()
                emit(FirebaseResponse.Success(authResult))
            } catch (e: FirebaseAuthException) {
                emit(FirebaseResponse.Error(userMessage(e.errorCode)))
            } catch (e: FirebaseException) {
                emit(FirebaseResponse.Error("Autentikasi gagal. Silakan coba lagi."))
            }
        }
    }

    suspend fun logoutFromFirebase() : Flow<FirebaseResponse<Boolean>> {
        return flow {
            try {
                firebaseAuth.signOut()
                emit(FirebaseResponse.Success(true))
            } catch (e: FirebaseAuthException){
                emit(FirebaseResponse.Error("Autentikasi gagal. Silakan coba lagi."))
            } catch (e: FirebaseException) {
                emit(FirebaseResponse.Error("Autentikasi gagal. Silakan coba lagi."))
            }
        }.flowOn(Dispatchers.IO)
    }

    suspend fun resetPassword(email: String) : Flow<FirebaseResponse<Boolean>> {
        return flow {
            try {
                firebaseAuth.sendPasswordResetEmail(email).await()
                emit(FirebaseResponse.Success(true))
            } catch (e: FirebaseAuthException) {
                emit(FirebaseResponse.Error(userMessage(e.errorCode)))
            } catch (e: FirebaseException) {
                emit(FirebaseResponse.Error("Autentikasi gagal. Silakan coba lagi."))
            }
        }
    }

    suspend fun changeEmail(email: String) : Flow<FirebaseResponse<Boolean>> {
        return flow {
            try {
                //val credential = EmailAuthProvider.getCredential(oldEmail, password)
                //firebaseAuth.currentUser?.reauthenticate(credential)?.await()
                firebaseAuth.currentUser?.updateEmail(email)?.await()
                emit(FirebaseResponse.Success(true))
            } catch (e: FirebaseAuthException) {
                emit(FirebaseResponse.Error(userMessage(e.errorCode)))
            } catch (e: FirebaseException) {
                emit(FirebaseResponse.Error("Autentikasi gagal. Silakan coba lagi."))
            }
        }
    }

    suspend fun updatePassword(password: String): Flow<FirebaseResponse<Boolean>> = flow {
        try {
            val user = firebaseAuth.currentUser
                ?: throw IllegalStateException("Sesi pengguna tidak tersedia")
            user.updatePassword(password).await()
            emit(FirebaseResponse.Success(true))
        } catch (e: FirebaseAuthException) {
            emit(FirebaseResponse.Error(userMessage(e.errorCode)))
        } catch (e: FirebaseException) {
            emit(FirebaseResponse.Error("Autentikasi gagal. Silakan coba lagi."))
        } catch (e: IllegalStateException) {
            emit(FirebaseResponse.Error("Sesi pengguna tidak tersedia"))
        }
    }

    fun isUserSigned() : Flow<Boolean> = flow {
        if (firebaseAuth.currentUser != null) {
            emit(true)
        } else {
            emit(false)
        }
    }

    fun getUidUser() = firebaseAuth.currentUser!!.uid
    fun currentUserEmail() = firebaseAuth.currentUser?.email
}
