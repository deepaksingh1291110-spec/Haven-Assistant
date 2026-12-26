package com.haven.assistant.accessibility

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Which apps, screens and fields the assistant may never touch. These rules are in app
 * code, so the model cannot change them.
 */
object ScreenSafety {

    /** Chat apps with payments inside. Their payment screens and buttons are blocked instead. */
    private val CHAT_APPS = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger",
        "org.telegram.messenger.web", "com.instagram.android",
    )

    private val PAYMENT_APPS = setOf(
        "com.google.android.apps.nbu.paisa.user", "com.google.android.apps.walletnfcrel",
        "com.phonepe.app", "net.one97.paytm", "in.org.npci.upiapp", "in.amazon.mShop.android.shopping",
        "com.dreamplug.androidapp", "com.mobikwik_new", "com.freecharge.android",
        "com.bharatpe.app", "com.naviapp", "money.super.payments", "com.paypal.android.p2pmobile",
        "com.sbi.lotusintouch", "com.sbi.upi", "com.csam.icici.bank.imobile",
        "com.snapwork.hdfc", "com.axis.mobile", "com.msf.kbank.mobile",
    )

    /** These could change permissions or install apps. */
    private val SYSTEM_APPS = setOf(
        "com.android.settings", "com.android.permissioncontroller",
        "com.google.android.permissioncontroller", "com.android.packageinstaller",
        "com.google.android.packageinstaller",
    )

    private val PAYMENT_SCREEN_TEXTS = listOf(
        "enter upi pin", "enter your upi pin", "enter 4-digit upi pin", "enter 6-digit upi pin",
        "proceed to pay", "pay securely", "enter card number", "enter cvv",
    )

    private val SECRET_HINTS = Regex(
        "\\b(password|passcode|pin|upi pin|otp|cvv|card number|verification code)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** Returns why this app may not be read or controlled, or null if it may. */
    fun appBlockReason(context: Context, packageName: String, allowed: Set<String>): String? =
        neverReason(context, packageName)
            ?: if (packageName in allowed) null else "This app is not in your allowed list."

    /** For the app list: an app with a reason here can never be ticked. */
    fun neverReason(context: Context, packageName: String): String? = when {
        packageName == context.packageName -> "Haven does not control itself."
        packageName in SYSTEM_APPS -> "Settings and installer screens are always blocked."
        isPaymentApp(context, packageName) -> "Payment and bank apps are always blocked."
        else -> null
    }

    fun isPaymentApp(context: Context, packageName: String): Boolean {
        if (packageName in CHAT_APPS) return false
        if (packageName in PAYMENT_APPS) return true
        val manager = context.packageManager
        // An app that cannot be identified is treated as unsafe.
        val label = try {
            manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            return true
        }
        return soundsLikeMoney(packageName) || soundsLikeMoney(label) || handlesUpi(manager, packageName)
    }

    /** True when any text on the screen shows that a payment is being made. */
    fun isPaymentScreen(texts: List<String>): Boolean =
        texts.any { text ->
            val lower = text.lowercase()
            PAYMENT_SCREEN_TEXTS.any { it in lower }
        }

    /** Fields the assistant must never read or type into. */
    fun isSecretField(isPassword: Boolean, label: String): Boolean =
        isPassword || SECRET_HINTS.containsMatchIn(label)

    private fun soundsLikeMoney(name: String): Boolean {
        val lower = name.lowercase()
        if ("bank" in lower || "paytm" in lower || "wallet" in lower) return true
        return lower.split('.', '_', ' ', '-').any { it == "upi" || it.endsWith("pay") }
    }

    // Catches UPI apps that are not in the list above.
    private fun handlesUpi(manager: PackageManager, packageName: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay")).setPackage(packageName)
        return manager.queryIntentActivities(intent, PackageManager.MATCH_ALL).isNotEmpty()
    }
}
