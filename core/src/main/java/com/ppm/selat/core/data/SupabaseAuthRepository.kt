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
import com.ppm.selat.core.domain.model.ProfileUpdate
import com.ppm.selat.core.domain.model.BirthInformation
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
    private val accountOperationGuard = AccountOperationGuard()
    private val mutableAuthState = MutableStateFlow<AuthenticationState>(AuthenticationState.Initializing)
    private val mutableUser = MutableStateFlow(UserData())
    @Volatile private var passwordRecoveryPending = false
    @Volatile private var awaitingEmailVerification = false
    @Volatile private var callbackTransitionPending = false
    @Volatile private var completedRecoveryUserId: String? = null

    init {
        scope.launch {
            client.auth.sessionStatus.collectLatest { status ->
                when (status) {
                    is SessionStatus.Initializing -> {
                        accountOperationGuard.onSessionIdentityChanged(null)
                        transitionAuthState(AuthenticationState.Initializing)
                    }
                    is SessionStatus.NotAuthenticated -> {
                        accountOperationGuard.onSessionIdentityChanged(null)
                        transitionAuthState(if (awaitingEmailVerification) AuthenticationState.AwaitingEmailVerification
                            else AuthenticationState.Unauthenticated
                        )
                        mutableUser.value = UserData()
                        passwordRecoveryPending = false
                    }
                    is SessionStatus.Authenticated -> {
                        if (callbackTransitionPending) return@collectLatest
                        val userId = status.session.user?.id
                        if (userId.isNullOrBlank()) {
                            transitionAuthState(AuthenticationState.SessionError(AppError.InvalidData))
                            mutableUser.value = UserData()
                        } else {
                            accountOperationGuard.onSessionIdentityChanged(userId)
                            awaitingEmailVerification = false
                            transitionAuthState(authenticatedSessionState(
                                userId = userId,
                                sessionType = status.session.type,
                                recoveryPending = passwordRecoveryPending,
                                completedRecoveryUserId = completedRecoveryUserId,
                            ), ownerUserId = userId)
                            loadProfile(userId)
                        }
                    }
                    is SessionStatus.RefreshFailure -> {
                        // Keep a still-valid local identity while the SDK reports transient refresh failure.
                        val currentId = (mutableAuthState.value as? AuthenticationState.Authenticated)?.userId
                        if (currentId == null) {
                            transitionAuthState(AuthenticationState.SessionError(AppError.NetworkUnavailable))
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
        accountOperationGuard.onSessionIdentityChanged(userId)
        val lease = captureOperationLease(userId)
        val profile = try {
            fetchProfile(userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            UserData(id = userId, email = client.auth.currentUserOrNull()?.email)
        }
        ensureOperationLease(lease)
        setUser(userId, profile, client.auth.currentUserOrNull()?.email, lease)
        transitionAuthState(AuthenticationState.Authenticated(userId), ownerUserId = userId)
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
            transitionAuthState(AuthenticationState.AwaitingEmailVerification)
            emit(Resource.Success(true))
        } else {
            val userId = user.id
            accountOperationGuard.onSessionIdentityChanged(userId)
            val lease = captureOperationLease(userId)
            val currentProfile = try {
                fetchProfile(userId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (currentProfile?.name.isNullOrBlank()) {
                ensureOperationLease(lease)
                updateProfileField(userId, "full_name", registerData.name.trim())
            }
            ensureOperationLease(lease)
            val profile = fetchProfile(userId)
            ensureOperationLease(lease)
            setUser(userId, profile, user.email, lease)
            ensureOperationLease(lease)
            transitionAuthState(AuthenticationState.Authenticated(userId), ownerUserId = userId)
            emit(Resource.Success(true))
        }
    }.safeAuthFlow()

    override fun observeUser(): StateFlow<UserData> = mutableUser.asStateFlow()
    override fun retrieveProfile(): Flow<Resource<UserData>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val lease = captureOperationLease(userId)
        val profile = fetchProfile(userId)
        ensureOperationLease(lease)
        val currentUser = client.auth.currentUserOrNull()
        val ownedProfile = profile.copy(
            id = userId,
            email = currentUser?.email,
            pendingEmail = currentUser?.newEmail,
        )
        setUser(userId, profile, currentUser?.email, lease)
        ensureOperationLease(lease)
        emit(Resource.Success(ownedProfile))
    }.safeAuthFlow()
    override fun observeAuthentication(): Flow<Boolean> = mutableAuthState.asStateFlow()
        .map { it is AuthenticationState.Authenticated }
    override fun observeAuthenticationState(): Flow<AuthenticationState> = mutableAuthState.asStateFlow()

    override fun signOut(): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        client.auth.signOut()
        accountOperationGuard.onSessionIdentityChanged(null)
        awaitingEmailVerification = false
        passwordRecoveryPending = false
        completedRecoveryUserId = null
        mutableUser.value = UserData()
        transitionAuthState(AuthenticationState.Unauthenticated)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun updateProfile(typeDataEdit: TypeDataEdit, data: String, pass: String): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val lease = captureOperationLease(userId)
        when (typeDataEdit) {
            TypeDataEdit.NAME -> updateProfileField(userId, "full_name", data.trim())
            TypeDataEdit.PHONE -> updateProfileField(userId, "phone", data.trim())
            TypeDataEdit.JOB -> updateProfileField(userId, "occupation", data.trim())
            TypeDataEdit.ADDRESS -> updateProfileField(userId, "address", data.trim())
            TypeDataEdit.PDOB -> {
                throw IllegalArgumentException("Tempat dan tanggal lahir harus dikirim sebagai data terpisah.")
            }
            TypeDataEdit.EMAIL -> {
                ensureOperationLease(lease)
                client.auth.updateUser { email = data.trim() }
            }
        }
        ensureOperationLease(lease)
        val profile = fetchProfile(userId)
        ensureOperationLease(lease)
        setUser(userId, profile, client.auth.currentUserOrNull()?.email, lease)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun updateProfile(update: ProfileUpdate): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val lease = captureOperationLease(userId)
        updateProfileFields(userId, profilePatchColumns(update))
        ensureOperationLease(lease)
        val profile = fetchProfile(userId)
        ensureOperationLease(lease)
        setUser(userId, profile, client.auth.currentUserOrNull()?.email, lease)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun updateBirthInformation(information: BirthInformation): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val lease = captureOperationLease(userId)
        updateProfileFields(userId, birthInformationPatch(information))
        ensureOperationLease(lease)
        val profile = fetchProfile(userId)
        ensureOperationLease(lease)
        setUser(userId, profile, client.auth.currentUserOrNull()?.email, lease)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun updatePhoto(photoUri: String): Flow<Resource<String>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val lease = captureOperationLease(userId)
        val uri = Uri.parse(photoUri)
        val mime = context.contentResolver.getType(uri)?.lowercase()
        if (mime !in setOf("image/jpeg", "image/png", "image/webp")) {
            throw IllegalArgumentException("Gunakan gambar JPEG, PNG, atau WebP.")
        }
        val webp = withContext(Dispatchers.IO) { prepareAvatar(uri) }
        ensureOperationLease(lease)
        val bucket = client.storage.from("avatars")
        val newPath = "$userId/${java.util.UUID.randomUUID()}.webp"
        val oldPath = fetchProfile(userId).photoUrl
        ensureOperationLease(lease)
        bucket.upload(newPath, webp) {
            upsert = false
            contentType = io.ktor.http.ContentType("image", "webp")
        }
        try {
            ensureOperationLease(lease)
            updateAvatarReference(userId, oldPath, newPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val referenced = try {
                ensureOperationLease(lease)
                fetchProfile(userId).photoUrl == newPath
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                true // An ambiguous read must preserve the candidate object.
            }
            if (!referenced) {
                try {
                    ensureOperationLease(lease)
                    bucket.delete(listOf(newPath))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Orphan cleanup is best effort; the profile reference remains authoritative.
                }
            }
            throw error
        }
        ensureOperationLease(lease)
        val profile = fetchProfile(userId)
        ensureOperationLease(lease)
        setUser(userId, profile, client.auth.currentUserOrNull()?.email, lease)
        if (!oldPath.isNullOrBlank() && oldPath.startsWith("$userId/") && oldPath != newPath) {
            try {
                ensureOperationLease(lease)
                bucket.delete(listOf(oldPath))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the new reference; stale objects can be cleaned later through Storage API.
            }
        }
        emit(Resource.Success(newPath))
    }.safeAuthFlow()

    override fun downloadAvatar(): Flow<Resource<ByteArray>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val lease = captureOperationLease(userId)
        val path = fetchProfile(userId).photoUrl
            ?: throw NoSuchElementException("Foto profil belum tersedia.")
        if (!path.startsWith("$userId/")) throw IllegalStateException("Avatar ownership mismatch")
        val image = client.storage.from("avatars").downloadAuthenticated(path)
        ensureOperationLease(lease)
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

    override fun requestPasswordRecoveryForUser(userId: String, email: String): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        val currentUser = client.auth.currentUserOrNull()
            ?: throw IllegalStateException("Sesi pengguna tidak tersedia.")
        if (currentUser.id != userId || !currentUser.email.equals(email.trim(), ignoreCase = true)) {
            throw IllegalStateException("Identitas pengguna berubah. Muat ulang akun lalu coba lagi.")
        }
        val lease = captureOperationLease(userId)
        ensureOperationLease(lease)
        client.auth.resetPasswordForEmail(email.trim())
        ensureOperationLease(lease)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun updatePassword(password: String): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        val userId = requireUserId()
        val lease = captureOperationLease(userId)
        ensureOperationLease(lease)
        client.auth.updateUser { this.password = password }
        ensureOperationLease(lease)
        passwordRecoveryPending = false
        val activeUserId = client.auth.currentUserOrNull()?.id ?: throw IllegalStateException("Sesi pengguna tidak tersedia.")
        completedRecoveryUserId = userId
        transitionAuthState(AuthenticationState.Authenticated(activeUserId), ownerUserId = userId)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun processAuthCallback(code: String, recoveryFlow: Boolean): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        if (code.isBlank() || code.length > 4096) throw IllegalArgumentException("Callback tidak valid.")
        callbackTransitionPending = true
        val session = try {
            client.auth.exchangeCodeForSession(code)
        } finally {
            callbackTransitionPending = false
        }
        val userId = session.user?.id ?: throw IllegalStateException("Sesi callback tidak valid.")
        accountOperationGuard.onSessionIdentityChanged(userId)
        val lease = captureOperationLease(userId)
        awaitingEmailVerification = false
        // A URL hint can only restrict privileges; the signed Auth session type is also checked.
        val recovery = recoveryFlow || session.type.equals("recovery", ignoreCase = true)
        passwordRecoveryPending = recovery
        completedRecoveryUserId = null
        val profile = fetchProfile(userId)
        ensureOperationLease(lease)
        setUser(userId, profile, session.user?.email, lease)
        ensureOperationLease(lease)
        transitionAuthState(
            if (recovery) AuthenticationState.PasswordRecovery else AuthenticationState.Authenticated(userId),
            ownerUserId = userId,
        )
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun refreshAuthIdentity(): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        client.auth.refreshCurrentSession()
        client.auth.awaitInitialization()
        val userId = client.auth.currentUserOrNull()?.id
            ?: throw IllegalStateException("Sesi pengguna tidak tersedia setelah konfirmasi email.")
        val lease = captureOperationLease(userId)
        val authUser = client.auth.currentUserOrNull()
            ?: throw IllegalStateException("Identitas Auth tidak tersedia setelah konfirmasi email.")
        val profile = fetchProfile(userId)
        ensureOperationLease(lease)
        setUser(userId, profile, authUser.email, lease)
        ensureOperationLease(lease)
        transitionAuthState(AuthenticationState.Authenticated(userId), ownerUserId = userId)
        emit(Resource.Success(true))
    }.safeAuthFlow()

    override fun getPIN(): Flow<Resource<String>> = unsupported("PIN hanya tersedia pada Firebase legacy.")
    override fun setPIN(PIN: String): Flow<Resource<Boolean>> = unsupported("PIN hanya tersedia pada Firebase legacy.")
    override fun getHistoryLogin(): Flow<Resource<List<List<String>>>> = unsupported("Riwayat login belum tersedia di migration environment.")

    private suspend fun loadProfile(userId: String) {
        val lease = captureOperationLease(userId) ?: return
        try {
            val dto = fetchProfile(userId)
            if (ownsOperationLease(lease)) {
                setUser(userId, dto, client.auth.currentUserOrNull()?.email, lease)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Authentication stays valid; the profile screen can retry without reusing another account's cache.
            val currentUser = client.auth.currentUserOrNull()
            if (currentUser?.id == userId && ownsOperationLease(lease)) {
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

    private fun captureOperationLease(userId: String): AccountOperationGuard.Lease =
        accountOperationGuard.capture(userId) ?: throw CancellationException("Account changed")

    private fun ownsOperationLease(lease: AccountOperationGuard.Lease): Boolean =
        accountOperationGuard.stillOwns(lease, client.auth.currentUserOrNull()?.id)

    private fun ensureOperationLease(lease: AccountOperationGuard.Lease) {
        if (!ownsOperationLease(lease)) throw CancellationException("Account changed")
    }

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

    private fun setUser(
        userId: String,
        profile: UserData,
        email: String?,
        lease: AccountOperationGuard.Lease? = null,
    ) {
        if (client.auth.currentUserOrNull()?.id != userId || (lease != null && !ownsOperationLease(lease))) return
        val owned = profile.copy(
            id = userId,
            email = email,
            pendingEmail = client.auth.currentUserOrNull()?.newEmail,
        )
        mutableUser.value = owned
    }

    private fun transitionAuthState(state: AuthenticationState, ownerUserId: String? = null) {
        if (ownerUserId != null && client.auth.currentUserOrNull()?.id != ownerUserId) return
        mutableAuthState.value = state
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
            placeDateOfBirth = null,
            email = email,
            job = occupation,
            address = address,
            photoUrl = avatarPath,
            phone = phone,
            pendingEmail = null,
            birthInformation = BirthInformation.fromDatabase(birthPlace, birthDate),
        )
    }
}
