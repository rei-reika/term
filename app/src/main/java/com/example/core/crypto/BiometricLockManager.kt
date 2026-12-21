package com.example.core.crypto

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates BiometricPrompt + Device Credential lock and auto-lock timeout tracking.
 */
class BiometricLockManager(private val context: Context) {

    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    private var lastBackgroundTimestampMs: Long = 0L

    private fun allowedAuthenticators(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }

    fun canAuthenticate(): Boolean = runCatching {
        val manager = BiometricManager.from(context)
        manager.canAuthenticate(allowedAuthenticators()) == BiometricManager.BIOMETRIC_SUCCESS
    }.getOrDefault(false)

    fun lockNow() {
        _isLocked.value = true
    }

    fun unlock() {
        _isLocked.value = false
    }

    fun onAppBackgrounded() {
        lastBackgroundTimestampMs = System.currentTimeMillis()
    }

    fun onAppForegrounded(lockEnabled: Boolean, autoLockTimeoutSec: Int) {
        if (!lockEnabled) {
            _isLocked.value = false
            return
        }
        if (lastBackgroundTimestampMs == 0L) {
            _isLocked.value = true
            return
        }
        val elapsedSec = (System.currentTimeMillis() - lastBackgroundTimestampMs) / 1000L
        if (autoLockTimeoutSec == 0 || elapsedSec >= autoLockTimeoutSec) {
            _isLocked.value = true
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String = "Unlock TermVault",
        subtitle: String = "Verify your identity to access SSH keys and credentials",
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        runCatching {
            val executor = ContextCompat.getMainExecutor(activity)
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    _isLocked.value = false
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    onError(errString.toString())
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    onError("Biometric verification failed. Try again.")
                }
            }

            val prompt = BiometricPrompt(activity, executor, callback)
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(allowedAuthenticators())
                .build()
            prompt.authenticate(info)
        }.onFailure { err ->
            onError(err.message ?: "Unable to open biometric prompt")
        }
    }
}
