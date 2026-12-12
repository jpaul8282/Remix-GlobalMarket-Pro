package com.example.data

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPasswordOption
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PasswordCredential
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.fragment.app.FragmentActivity
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

enum class BiometricHardwareStatus {
    AVAILABLE_BIOMETRIC_OR_CREDENTIAL,
    BIOMETRIC_ONLY,
    NONE_ENROLLED,
    HARDWARE_UNAVAILABLE,
    NO_HARDWARE
}

data class BiometricCapabilityReport(
    val status: BiometricHardwareStatus = BiometricHardwareStatus.AVAILABLE_BIOMETRIC_OR_CREDENTIAL,
    val summaryLabel: String = "Biometric & Jetpack Credentials Ready",
    val supportsStrongBiometric: Boolean = false,
    val supportsDeviceCredential: Boolean = false,
    val supportsJetpackCredentials: Boolean = true
)

sealed interface SimulatorAuthResult {
    data class Verified(
        val methodLabel: String,
        val credentialType: String,
        val timestampMs: Long = System.currentTimeMillis()
    ) : SimulatorAuthResult

    data class EnrollmentRequired(
        val enrollIntent: Intent,
        val message: String
    ) : SimulatorAuthResult

    data object Cancelled : SimulatorAuthResult

    data class Failed(
        val message: String
    ) : SimulatorAuthResult
}

data class SimulatorSecurityState(
    val isBiometricGuardEnabled: Boolean = true,
    val isLocked: Boolean = false,
    val isAuthenticating: Boolean = false,
    val capabilitySummary: String = "BiometricPrompt + Jetpack Credentials",
    val hardwareStatus: BiometricHardwareStatus = BiometricHardwareStatus.AVAILABLE_BIOMETRIC_OR_CREDENTIAL,
    val supportsStrongBiometric: Boolean = false,
    val needsEnrollment: Boolean = false,
    val lastUnlockMethod: String? = null,
    val lastCredentialType: String? = null,
    val lastUnlockedAtMs: Long? = null,
    val errorMessage: String? = null
)

interface SimulatorSecurityGateway {
    fun inspectCapability(context: Context): BiometricCapabilityReport
    fun authenticateBiometric(context: Context, onResult: (SimulatorAuthResult) -> Unit)
    suspend fun authenticateWithJetpackCredentials(context: Context): SimulatorAuthResult
    fun createBiometricEnrollIntent(): Intent
}

/**
 * Production Android BiometricPrompt + Jetpack CredentialManager authenticator
 * securing access to the GlobalMarket Pro Transaction Simulator.
 */
class AndroidSimulatorSecurityGateway : SimulatorSecurityGateway {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val SIMULATOR_BIOMETRIC_KEY_ALIAS = "globalmarket_simulator_biometric_key"
    }

    private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
        is FragmentActivity -> this
        is ContextWrapper -> baseContext.findFragmentActivity()
        else -> null
    }

    override fun inspectCapability(context: Context): BiometricCapabilityReport {
        val biometricManager = BiometricManager.from(context)
        val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isDeviceSecure = keyguardManager?.isDeviceSecure == true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val combinedCode = biometricManager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            val strongCode = biometricManager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG
            )
            val strongReady = strongCode == BiometricManager.BIOMETRIC_SUCCESS

            return when (combinedCode) {
                BiometricManager.BIOMETRIC_SUCCESS -> BiometricCapabilityReport(
                    status = BiometricHardwareStatus.AVAILABLE_BIOMETRIC_OR_CREDENTIAL,
                    summaryLabel = if (strongReady) {
                        "Class 3 Biometric + Jetpack Credentials Ready"
                    } else {
                        "Device Credential + Jetpack Credentials Ready"
                    },
                    supportsStrongBiometric = strongReady,
                    supportsDeviceCredential = isDeviceSecure,
                    supportsJetpackCredentials = true
                )

                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricCapabilityReport(
                    status = BiometricHardwareStatus.NONE_ENROLLED,
                    summaryLabel = "No Biometrics Enrolled • Jetpack Credentials Available",
                    supportsStrongBiometric = false,
                    supportsDeviceCredential = isDeviceSecure,
                    supportsJetpackCredentials = true
                )

                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> BiometricCapabilityReport(
                    status = BiometricHardwareStatus.HARDWARE_UNAVAILABLE,
                    summaryLabel = "Biometric Sensor Busy • Use Jetpack Credentials",
                    supportsStrongBiometric = false,
                    supportsDeviceCredential = isDeviceSecure,
                    supportsJetpackCredentials = true
                )

                else -> BiometricCapabilityReport(
                    status = BiometricHardwareStatus.NO_HARDWARE,
                    summaryLabel = "Jetpack Credentials Verification Active",
                    supportsStrongBiometric = false,
                    supportsDeviceCredential = isDeviceSecure,
                    supportsJetpackCredentials = true
                )
            }
        } else {
            @Suppress("DEPRECATION")
            val weakCode = biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            return when {
                weakCode == BiometricManager.BIOMETRIC_SUCCESS -> BiometricCapabilityReport(
                    status = BiometricHardwareStatus.BIOMETRIC_ONLY,
                    summaryLabel = "Biometric + Jetpack Credentials Ready",
                    supportsStrongBiometric = false,
                    supportsDeviceCredential = isDeviceSecure,
                    supportsJetpackCredentials = true
                )

                weakCode == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricCapabilityReport(
                    status = BiometricHardwareStatus.NONE_ENROLLED,
                    summaryLabel = "No Biometrics Enrolled • Jetpack Credentials Available",
                    supportsStrongBiometric = false,
                    supportsDeviceCredential = isDeviceSecure,
                    supportsJetpackCredentials = true
                )

                else -> BiometricCapabilityReport(
                    status = BiometricHardwareStatus.NO_HARDWARE,
                    summaryLabel = "Jetpack Credentials Verification Active",
                    supportsStrongBiometric = false,
                    supportsDeviceCredential = isDeviceSecure,
                    supportsJetpackCredentials = true
                )
            }
        }
    }

    override fun createBiometricEnrollIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                putExtra(
                    Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
    }

    override fun authenticateBiometric(context: Context, onResult: (SimulatorAuthResult) -> Unit) {
        val activity = context.findFragmentActivity()
        if (activity == null) {
            onResult(
                SimulatorAuthResult.Failed(
                    "Foreground FragmentActivity unavailable for BiometricPrompt. Use Jetpack Credentials verification."
                )
            )
            return
        }

        val capability = inspectCapability(context)
        if (capability.status == BiometricHardwareStatus.NONE_ENROLLED) {
            onResult(
                SimulatorAuthResult.EnrollmentRequired(
                    enrollIntent = createBiometricEnrollIntent(),
                    message = "Enroll a fingerprint, face, or screen lock credential in Settings, or unlock via Jetpack Credentials."
                )
            )
            return
        }

        if (capability.status == BiometricHardwareStatus.NO_HARDWARE ||
            capability.status == BiometricHardwareStatus.HARDWARE_UNAVAILABLE
        ) {
            onResult(
                SimulatorAuthResult.Failed(
                    "Biometric hardware unavailable on this device. Verify with Jetpack Credentials instead."
                )
            )
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val biometricPrompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    when (errorCode) {
                        BiometricPrompt.ERROR_USER_CANCELED,
                        BiometricPrompt.ERROR_CANCELED,
                        BiometricPrompt.ERROR_NEGATIVE_BUTTON -> onResult(SimulatorAuthResult.Cancelled)

                        BiometricPrompt.ERROR_NO_BIOMETRICS,
                        BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL -> onResult(
                            SimulatorAuthResult.EnrollmentRequired(
                                enrollIntent = createBiometricEnrollIntent(),
                                message = errString.toString()
                            )
                        )

                        else -> onResult(
                            SimulatorAuthResult.Failed(errString.toString().ifBlank { "Biometric authentication error ($errorCode)" })
                        )
                    }
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    val methodLabel = when (result.authenticationType) {
                        BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL -> "Device Credential (PIN / Pattern)"
                        BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC -> "Biometric Sensor"
                        else -> "BiometricPrompt"
                    }
                    val credType = if (result.cryptoObject != null) {
                        "Hardware Keystore Biometric"
                    } else {
                        "BiometricPrompt"
                    }
                    onResult(
                        SimulatorAuthResult.Verified(
                            methodLabel = methodLabel,
                            credentialType = credType
                        )
                    )
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    // Keep prompt open for retry; BiometricPrompt handles attempt feedback natively
                }
            }
        )

        val promptInfoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Transaction Simulator")
            .setSubtitle("Verify identity to access localized FX & payment simulation")
            .setConfirmationRequired(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            promptInfoBuilder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            promptInfoBuilder
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .setNegativeButtonText("Use Jetpack Credentials")
        }

        val promptInfo = promptInfoBuilder.build()

        // Bind hardware-backed Android Keystore CryptoObject when Strong Biometric alone is supported cleanly
        val cryptoObject = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && capability.supportsStrongBiometric) {
            createOptionalCryptoObject()
        } else {
            null
        }

        if (cryptoObject != null) {
            try {
                biometricPrompt.authenticate(promptInfo, cryptoObject)
            } catch (_: Exception) {
                biometricPrompt.authenticate(promptInfo)
            }
        } else {
            biometricPrompt.authenticate(promptInfo)
        }
    }

    override suspend fun authenticateWithJetpackCredentials(context: Context): SimulatorAuthResult {
        val credentialManager = CredentialManager.create(context)
        val serverClientId = runCatching {
            context.getString(R.string.default_web_client_id)
        }.getOrNull()?.trim().orEmpty()

        val request = buildJetpackCredentialRequest(
            serverClientId = serverClientId,
            filterByAuthorizedAccounts = true,
            passkeyRequestJson = null
        )

        return try {
            val targetContext = context.findFragmentActivity() ?: context
            val response = credentialManager.getCredential(
                context = targetContext,
                request = request
            )
            handleJetpackCredentialResponse(response.credential)
        } catch (e: CancellationException) {
            throw e
        } catch (_: GetCredentialCancellationException) {
            SimulatorAuthResult.Cancelled
        } catch (_: NoCredentialException) {
            // Retry with explicit Sign-In With Google option if no authorized credential was cached
            if (serverClientId.isBlank()) {
                return SimulatorAuthResult.Failed(
                    "No saved Jetpack Credentials found on this device. Configure a Google account or device passkey."
                )
            }
            val fallbackRequest = GetCredentialRequest.Builder()
                .addCredentialOption(GetSignInWithGoogleOption.Builder(serverClientId).build())
                .addCredentialOption(GetPasswordOption())
                .build()
            try {
                val targetContext = context.findFragmentActivity() ?: context
                val fallbackResponse = credentialManager.getCredential(
                    context = targetContext,
                    request = fallbackRequest
                )
                handleJetpackCredentialResponse(fallbackResponse.credential)
            } catch (e: CancellationException) {
                throw e
            } catch (_: GetCredentialCancellationException) {
                SimulatorAuthResult.Cancelled
            } catch (ex: NoCredentialException) {
                SimulatorAuthResult.Failed(
                    ex.localizedMessage ?: "No Jetpack Credentials available on device."
                )
            } catch (ex: GetCredentialException) {
                SimulatorAuthResult.Failed(
                    ex.localizedMessage ?: "Jetpack Credentials verification failed"
                )
            }
        } catch (e: GetCredentialException) {
            SimulatorAuthResult.Failed(
                e.localizedMessage ?: "Jetpack Credentials authentication failed"
            )
        } catch (e: Exception) {
            SimulatorAuthResult.Failed(
                e.localizedMessage ?: "Unable to verify via Jetpack Credentials"
            )
        }
    }

    private suspend fun handleJetpackCredentialResponse(credential: androidx.credentials.Credential): SimulatorAuthResult {
        return when (credential) {
            is PublicKeyCredential -> {
                SimulatorAuthResult.Verified(
                    methodLabel = "Jetpack Credentials (Biometric Passkey)",
                    credentialType = credential.type
                )
            }

            is PasswordCredential -> {
                SimulatorAuthResult.Verified(
                    methodLabel = "Jetpack Credentials (Saved Credential)",
                    credentialType = credential.type
                )
            }

            is CustomCredential -> {
                if (credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                    val activeUser = runCatching { Firebase.auth.currentUser }.getOrNull()
                    if (activeUser != null) {
                        val authCred = GoogleAuthProvider.getCredential(googleToken, null)
                        activeUser.reauthenticate(authCred).await()
                    }
                    SimulatorAuthResult.Verified(
                        methodLabel = "Jetpack Credential Manager (Verified Identity)",
                        credentialType = TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                    )
                } else {
                    SimulatorAuthResult.Verified(
                        methodLabel = "Jetpack Credential Manager",
                        credentialType = credential.type
                    )
                }
            }

            else -> SimulatorAuthResult.Failed("Unsupported credential type: ${credential.type}")
        }
    }

    fun buildJetpackCredentialRequest(
        serverClientId: String,
        filterByAuthorizedAccounts: Boolean = true,
        passkeyRequestJson: String? = null
    ): GetCredentialRequest {
        val builder = GetCredentialRequest.Builder()
        if (!passkeyRequestJson.isNullOrBlank()) {
            builder.addCredentialOption(GetPublicKeyCredentialOption(passkeyRequestJson))
        }
        if (serverClientId.isNotBlank()) {
            builder.addCredentialOption(
                GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(filterByAuthorizedAccounts)
                    .setServerClientId(serverClientId)
                    .setAutoSelectEnabled(false)
                    .build()
            )
        }
        builder.addCredentialOption(GetPasswordOption())
        return builder.build()
    }

    private fun createOptionalCryptoObject(): BiometricPrompt.CryptoObject? {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (!keyStore.containsAlias(SIMULATOR_BIOMETRIC_KEY_ALIAS)) {
                val keyGenerator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES,
                    ANDROID_KEYSTORE
                )
                val specBuilder = KeyGenParameterSpec.Builder(
                    SIMULATOR_BIOMETRIC_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(true)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    specBuilder.setUserAuthenticationParameters(
                        0,
                        KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
                    )
                }
                keyGenerator.init(specBuilder.build())
                keyGenerator.generateKey()
            }
            val secretKey = keyStore.getKey(SIMULATOR_BIOMETRIC_KEY_ALIAS, null) as SecretKey
            val cipher = Cipher.getInstance(
                "${KeyProperties.KEY_ALGORITHM_AES}/${KeyProperties.BLOCK_MODE_GCM}/${KeyProperties.ENCRYPTION_PADDING_NONE}"
            )
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            BiometricPrompt.CryptoObject(cipher)
        } catch (_: Exception) {
            null
        }
    }
}
