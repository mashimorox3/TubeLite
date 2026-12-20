package com.tubelite.player.ui.vault

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest

/**
 * Local salted SHA-256 Passcode (PIN) manager for Private Mode.
 * Never stores plaintext PIN on disk and allows changing passcode anytime inside Private Mode.
 */
object VaultPasscodeManager {

    private const val PREFS_NAME = "tubelite_v_sec"
    private const val KEY_PIN_HASH = "p_hash"
    private const val SALT = "TubeLite#V18#Salt!"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasPasscode(context: Context): Boolean {
        return !prefs(context).getString(KEY_PIN_HASH, null).isNullOrBlank()
    }

    fun setPasscode(context: Context, pin: String): Boolean {
        val clean = pin.trim()
        if (!isValidPin(clean)) return false
        prefs(context).edit().putString(KEY_PIN_HASH, hashPin(clean)).apply()
        return true
    }

    fun verifyPasscode(context: Context, pin: String): Boolean {
        val saved = prefs(context).getString(KEY_PIN_HASH, null) ?: return false
        return saved == hashPin(pin.trim())
    }

    fun changePasscode(context: Context, currentPin: String, newPin: String): Boolean {
        if (!verifyPasscode(context, currentPin)) return false
        return setPasscode(context, newPin)
    }

    fun isValidPin(pin: String): Boolean {
        return pin.length in 4..6 && pin.all { it.isDigit() }
    }

    fun hashPin(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$SALT$pin".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
