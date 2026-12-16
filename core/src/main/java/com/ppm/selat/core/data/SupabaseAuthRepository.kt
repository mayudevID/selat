package com.ppm.selat.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri

import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.model.LoginData
import com.ppm.selat.core.domain.model.RegisterData
import com.ppm.selat.core.domain.model.TypeDataEdit
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.core.domain.repository.IAuthRepository
import com.ppm.selat.core.domain.result.AppError
import com.ppm.selat.core.domain.result.Resource
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.exception.AuthErrorCode
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Supabase implementation. Firebase-only PIN and login-history operations fail closed. */
class SupabaseAuthRepository(
    private val client: SupabaseClient,
    private val context: Context,
) : IAuthRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableAuthState = MutableStateFlow<AuthenticationState>(AuthenticationState.Initializing)
    private val mutableUser = MutableStateFlow(UserData())
    @Volatile private var passwordRecoveryPending = false
    @Volatile private var awaitingEmailVerification = false

    init {
        scope.launch {
            client.auth.sessionStatus.collectLatest { status ->
                when (status) {
                    is SessionStatus.Initializing -> mutableAuthState.value = AuthenticationState.Initializing
                    is SessionStatus.NotAuthenticated -> {
                        mutableAuthState.value = if (awaitingEmailVerification) AuthenticationState.AwaitingEmailVerification
                            else AuthenticationState.Unauthenticated
                        mutableUser.value = UserData()
                        passwordRecoveryPending = false
                    }
                    is SessionStatus.Authenticated -> {
                        val userId = status.session.user?.id
                        if (userId.isNullOrBlank()) {
                            mutableAuthState.value = AuthenticationState.SessionError(AppError.InvalidData)
                            mutableUser.value = UserData()
                        } else {
                            awaitingEmailVerification = false
                            mutableAuthState.value = if (passwordRecoveryPending || status.session.type.equals("recovery", ignoreCase = true)) AuthenticationState.PasswordRecovery
                                else AuthenticationState.Authenticated(userId)
                            loadProfile(userId)
                        }
                    }
                    is SessionStatus.RefreshFailure -> {
                        // Keep a still-valid local identity while the SDK reports transient refresh failure.
                        val currentId = (mutableAuthState.value as? AuthenticationState.Authenticated)?.userId
                        if (currentId == null) {
                            mutableAuthState.value = AuthenticationState.SessionError(AppError.NetworkUnavailable)
                        }
                    }
                }
            }
        }
    }

    override fun signIn(loginData: LoginData): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        awaitingEmailVerification = false
        client.auth.signInWith(Email) {
            email = loginData.email.trim()
            password = loginData.password
        }
        client.auth.awaitInitialization()
        val userId = client.auth.currentUserOrNull()?.id
            ?: throw IllegalStateException("Email belum diverifikasi atau sesi belum tersedia.")
        val profile = try {
            fetchProfile(userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            UserData(id = userId, email = client.auth.currentUserOrNull()?.email)
        }
        if (client.auth.currentUserOrNull()?.id != userId) {
            throw CancellationException("Account changed")
        }
        setUser(userId, profile, client.auth.currentUserOrNull()?.email)
        mutableAuthState.value = AuthenticationState.Authenticated(userId)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun signUp(registerData: RegisterData): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        client.auth.signUpWith(Email) {
            email = registerData.email.trim()
            password = registerData.password
            data = buildJsonObject { put("full_name", JsonPrimitive(registerData.name.trim())) }
        }
        client.auth.awaitInitialization()
        val user = client.auth.currentUserOrNull()
        if (user == null) {
            awaitingEmailVerification = true
            mutableAuthState.value = AuthenticationState.AwaitingEmailVerification
            emit(Resource.Success(true))
        } else {
            val userId = user.id
            val currentProfile = runCatching { fetchProfile(userId) }.getOrNull()
            if (currentProfile?.name.isNullOrBlank()) {
                updateProfileField(userId, "full_name", registerData.name.trim())
            }
            setUser(userId, fetchProfile(userId), user.email)
            mutableAuthState.value = AuthenticationState.Authenticated(userId)
            emit(Resource.Success(true))
        }
    }.safeAuthFlow()

    override fun observeUser(): StateFlow<UserData> = mutableUser.asStateFlow()
    override fun retrieveProfile(): Flow<Resource<UserData>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val profile = fetchProfile(userId)
        if (client.auth.currentUserOrNull()?.id != userId) throw CancellationException("Account changed")
        setUser(userId, profile, client.auth.currentUserOrNull()?.email)
        emit(Resource.Success(mutableUser.value))
    }.safeAuthFlow()
    override fun observeAuthentication(): Flow<Boolean> = mutableAuthState.asStateFlow()
        .map { it is AuthenticationState.Authenticated }
    override fun observeAuthenticationState(): Flow<AuthenticationState> = mutableAuthState.asStateFlow()

    override fun signOut(): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        client.auth.signOut()
        awaitingEmailVerification = false
        passwordRecoveryPending = false
        mutableUser.value = UserData()
        mutableAuthState.value = AuthenticationState.Unauthenticated
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun updateProfile(typeDataEdit: TypeDataEdit, data: String, pass: String): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        when (typeDataEdit) {
            TypeDataEdit.NAME -> updateProfileField(userId, "full_name", data.trim())
            TypeDataEdit.PHONE -> updateProfileField(userId, "phone", data.trim())
            TypeDataEdit.JOB -> updateProfileField(userId, "occupation", data.trim())
            TypeDataEdit.ADDRESS -> updateProfileField(userId, "address", data.trim())
            TypeDataEdit.PDOB -> {
                val parts = data.split(',', limit = 2).map(String::trim)
                if (parts.size != 2) throw IllegalArgumentException("Tanggal lahir tidak valid.")
                updateProfileFields(userId, mapOf("birth_place" to parts[0], "birth_date" to parts[1]))
            }
            TypeDataEdit.EMAIL -> {
                client.auth.updateUser { email = data.trim() }
            }
        }
        val profile = fetchProfile(userId)
        if (client.auth.currentUserOrNull()?.id != userId) throw CancellationException("Account changed")
        setUser(userId, profile, client.auth.currentUserOrNull()?.email)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun updatePhoto(photoUri: String): Flow<Resource<String>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val uri = Uri.parse(photoUri)
        val mime = context.contentResolver.getType(uri)?.lowercase()
        if (mime !in setOf("image/jpeg", "image/png", "image/webp")) {
            throw IllegalArgumentException("Gunakan gambar JPEG, PNG, atau WebP.")
        }
        val webp = withContext(Dispatchers.IO) { prepareAvatar(uri) }
        val bucket = client.storage.from("avatars")
        val newPath = "$userId/${java.util.UUID.randomUUID()}.webp"
        val oldPath = fetchProfile(userId).photoUrl
        bucket.upload(newPath, webp) {
            upsert = false
            contentType = io.ktor.http.ContentType("image", "webp")
        }
        try {
            updateAvatarReference(userId, oldPath, newPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val referenced = runCatching { fetchProfile(userId).photoUrl == newPath }.getOrDefault(true)
            if (!referenced) runCatching { bucket.delete(listOf(newPath)) }
            throw error
        }
        val profile = fetchProfile(userId)
        if (client.auth.currentUserOrNull()?.id != userId) throw CancellationException("Account changed")
        setUser(userId, profile, client.auth.currentUserOrNull()?.email)
        if (!oldPath.isNullOrBlank() && oldPath.startsWith("$userId/") && oldPath != newPath) {
            runCatching { bucket.delete(listOf(oldPath)) }
        }
        emit(Resource.Success(newPath))
    }.safeAuthFlow()

    override fun downloadAvatar(): Flow<Resource<ByteArray>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val path = fetchProfile(userId).photoUrl
            ?: throw NoSuchElementException("Foto profil belum tersedia.")
        if (!path.startsWith("$userId/")) throw IllegalStateException("Avatar ownership mismatch")
        val image = client.storage.from("avatars").downloadAuthenticated(path)
        if (client.auth.currentUserOrNull()?.id != userId) throw CancellationException("Account changed")
        emit(Resource.Success(image))
    }.safeAuthFlow()

    override fun saveNewUserData(user: UserData): Flow<Resource<Boolean>> = flow {
        emit(Resource.Error("Profile lokal tidak dapat digunakan untuk mengganti profile server."))
    }

    override fun resetPassword(email: String): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        client.auth.resetPasswordForEmail(email.trim())
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun updatePassword(password: String): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        requireUserId()
        client.auth.updateUser { this.password = password }
        passwordRecoveryPending = false
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun processAuthCallback(code: String): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        if (code.isBlank() || code.length > 4096) throw IllegalArgumentException("Callback tidak valid.")
        val session = client.auth.exchangeCodeForSession(code)
        val userId = session.user?.id ?: throw IllegalStateException("Sesi callback tidak valid.")
        awaitingEmailVerification = false
        val recovery = session.type.equals("recovery", ignoreCase = true)
        passwordRecoveryPending = recovery
        setUser(userId, fetchProfile(userId), session.user?.email)
        mutableAuthState.value = if (recovery) AuthenticationState.PasswordRecovery
            else AuthenticationState.Authenticated(userId)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun getPIN(): Flow<Resource<String>> = unsupported("PIN hanya tersedia pada Firebase legacy.")
    override fun setPIN(PIN: String): Flow<Resource<Boolean>> = unsupported("PIN hanya tersedia pada Firebase legacy.")
    override fun getHistoryLogin(): Flow<Resource<List<List<String>>>> = unsupported("Riwayat login belum tersedia di migration environment.")

    private suspend fun loadProfile(userId: String) {
        try {
            val dto = fetchProfile(userId)
            if (client.auth.currentUserOrNull()?.id == userId) {
                setUser(userId, dto, client.auth.currentUserOrNull()?.email)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Authentication stays valid; the profile screen can retry without reusing another account's cache.
            val currentUser = client.auth.currentUserOrNull()
            if (currentUser?.id == userId) {
                mutableUser.value = UserData(id = userId, email = currentUser.email)
            }
        }
    }

    private suspend fun fetchProfile(userId: String): UserData {
        val dto = client.from("profiles").select {
            filter { eq("id", userId) }
        }.decodeSingleOrNull<SupabaseProfileDto>() ?: throw NoSuchElementException("Profile not found")
        if (dto.id != userId) throw IllegalStateException("Profile ownership mismatch")
        return dto.toDomain(client.auth.currentUserOrNull()?.email)
    }

    private suspend fun updateProfileField(userId: String, column: String, value: String) {
        updateProfileFields(userId, mapOf(column to value))
    }

    private suspend fun updateProfileFields(userId: String, values: Map<String, String>) {
        val updated = client.from("profiles").update(values) {
            filter { eq("id", userId) }
            select()
        }.decodeList<SupabaseProfileDto>()
        if (updated.size != 1 || updated.single().id != userId) {
            throw NoSuchElementException("Profile tidak ditemukan atau tidak dapat diperbarui.")
        }
    }

    private suspend fun updateAvatarReference(userId: String, oldPath: String?, newPath: String) {
        val updated = client.from("profiles").update(mapOf("avatar_path" to newPath)) {
            filter {
                eq("id", userId)
                if (oldPath == null) exact("avatar_path", null) else eq("avatar_path", oldPath)
            }
            select()
        }.decodeList<SupabaseProfileDto>()
        if (updated.size != 1 || updated.single().id != userId || updated.single().avatarPath != newPath) {
            throw IllegalStateException("Foto profil berubah dari perangkat lain. Coba lagi.")
        }
    }

    private suspend fun requireUserId(): String = client.auth.currentUserOrNull()?.id
        ?: throw IllegalStateException("Sesi pengguna tidak tersedia.")

    private fun compressAvatar(bitmap: Bitmap): ByteArray {
        var quality = 88
        var result: ByteArray
        do {
            val output = java.io.ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.WEBP, quality, output)
            result = output.toByteArray()
            quality -= 8
        } while (result.size > 2 * 1024 * 1024 && quality >= 48)
        if (result.size > 2 * 1024 * 1024) throw IllegalArgumentException("Gambar melebihi batas 2 MiB setelah kompresi.")
        return result
    }

    private fun prepareAvatar(uri: Uri): ByteArray {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > 10 * 1024 * 1024) throw IllegalArgumentException("Ukuran gambar sumber terlalu besar.")
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        } ?: throw IllegalArgumentException("File gambar tidak dapat dibaca.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("File bukan gambar yang valid.")
        val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 2048)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("Gambar tidak dapat diproses.")
        return try { compressAvatar(bitmap) } finally { bitmap.recycle() }
    }

    private suspend fun setUser(userId: String, profile: UserData, email: String?) {
        if (client.auth.currentUserOrNull()?.id != userId) return
        val owned = profile.copy(
            id = userId,
            email = email,
            pendingEmail = client.auth.currentUserOrNull()?.newEmail,
        )
        mutableUser.value = owned
    }

    private fun <T> unsupported(message: String): Flow<Resource<T>> = flow {
        emit(Resource.Error(message))
    }

    private fun <T> Flow<Resource<T>>.safeAuthFlow(): Flow<Resource<T>> = catch { error ->
        if (error is CancellationException) throw error
        val appError = when {
            error is AuthRestException && error.errorCode == AuthErrorCode.InvalidCredentials -> AppError.InvalidCredentials
            error is AuthRestException && error.errorCode == AuthErrorCode.EmailNotConfirmed -> AppError.EmailNotVerified
            error is AuthRestException && error.errorCode in setOf(AuthErrorCode.OverRequestRateLimit, AuthErrorCode.OverEmailSendRateLimit) -> AppError.RateLimited
            error is AuthRestException && error.errorCode == AuthErrorCode.EmailExists -> AppError.Conflict
            error is AuthRestException && error.errorCode == AuthErrorCode.WeakPassword -> AppError.Validation
            error is java.net.UnknownHostException -> AppError.NetworkUnavailable
            error is java.net.SocketTimeoutException || error is io.ktor.client.plugins.HttpRequestTimeoutException -> AppError.Timeout
            error is IllegalArgumentException -> AppError.Validation
            error is NoSuchElementException -> AppError.NotFound
            error is IllegalStateException -> AppError.Unauthorized
            else -> AppError.Unknown
        }
        val message = when (appError) {
            AppError.InvalidCredentials -> "Email atau password tidak sesuai."
            AppError.EmailNotVerified -> "Verifikasi email Anda sebelum masuk."
            AppError.RateLimited -> "Terlalu banyak percobaan. Coba lagi nanti."
            AppError.Conflict -> "Permintaan tidak dapat diproses karena data sudah digunakan."
            AppError.NetworkUnavailable -> "Periksa koneksi internet Anda."
            AppError.Timeout -> "Permintaan terlalu lama. Coba lagi."
            AppError.Validation -> error.message ?: "Data tidak valid."
            AppError.NotFound -> "Data profil tidak ditemukan."
            AppError.Unauthorized -> error.message ?: "Sesi tidak valid."
            AppError.StorageFailure -> "Foto profil gagal diproses. Coba lagi."
            AppError.ConfigurationError -> "Konfigurasi Supabase tidak tersedia."
            else -> "Permintaan gagal. Silakan coba lagi."
        }
        emit(Resource.Error(message, error = appError))
    }

    @Serializable
    private data class SupabaseProfileDto(
        val id: String,
        @SerialName("full_name") val fullName: String? = null,
        val phone: String? = null,
        @SerialName("avatar_path") val avatarPath: String? = null,
        @SerialName("birth_date") val birthDate: String? = null,
        @SerialName("birth_place") val birthPlace: String? = null,
        val occupation: String? = null,
        val address: String? = null,
    ) {
        fun toDomain(email: String?) = UserData(
            id = id,
            name = fullName,
            placeDateOfBirth = listOfNotNull(birthPlace, birthDate).joinToString(", ").ifBlank { null },
            email = email,
            job = occupation,
            address = address,
            photoUrl = avatarPath,
            phone = phone,
            pendingEmail = null,
        )
    }
}
