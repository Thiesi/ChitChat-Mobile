package io.github.thiesi.chitchat.smoke

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.thiesi.chitchat.core.push.KeystorePushVault
import io.github.thiesi.chitchat.core.push.PushRecord
import io.github.thiesi.chitchat.core.push.UnifiedPushConnector
import io.github.thiesi.chitchat.core.push.VaultKeyManager
import java.io.File
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.unifiedpush.android.connector.UnifiedPush

/**
 * CI's push check in the shrunk build (#438 a). It is compiled into the app only with -Pccm.r8Smoke, in a build type that
 * shrinks exactly as release does and is never shipped. It runs the app's own push classes once, offline, with its own
 * vault file, Keystore alias and instance: never the real push record, never a server.
 *
 * Every value here is public: the RFC 8291 section 5 example (the sender's key doubles as the VAPID key). The results go to
 * logcat as fixed words that .github/scripts/r8_push_smoke.py reads.
 */
class PushSmokeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val context = applicationContext
        Thread {
            val vault = KeystorePushVault(File(context.noBackupFilesDir, "r8-smoke.enc"), "chitchat.r8smoke")
            val keys = VaultKeyManager(vault)
            report("decrypt") {
                vault.save(PushRecord("https://r8smoke.invalid", 1, 0, INSTANCE, RECEIVER_PRIVATE, RECEIVER_PUBLIC, AUTH))
                (keys.decrypt(INSTANCE, Base64.getUrlDecoder().decode(SEALED))?.decodeToString() == MESSAGE).toString()
            }
            report("registration") { register(context, keys) }
            report("cleanup") {
                UnifiedPushConnector(context, keys).unregister(INSTANCE)
                UnifiedPush.removeDistributor(context, keys)
                vault.clear()
                "true"
            }
            Log.i(TAG, "done")
        }.start()
    }

    /** Offline the distributor always refuses; its reason is the enum's name sent as text, which shrinking could rename. */
    private fun register(context: Context, keys: VaultKeyManager): String {
        val reasons = LinkedBlockingQueue<String>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                reasons += intent.getStringExtra("reason")?.takeIf { it.length <= 32 } ?: "missing"
            }
        }
        ContextCompat.registerReceiver(context, receiver,
            IntentFilter("org.unifiedpush.android.connector.REGISTRATION_FAILED"), ContextCompat.RECEIVER_NOT_EXPORTED)
        return try {
            UnifiedPush.saveDistributor(context, context.packageName)
            UnifiedPushConnector(context, keys).register(INSTANCE, SENDER_PUBLIC)
            reasons.poll(REGISTRATION_WAIT_SECONDS, TimeUnit.SECONDS) ?: "none"
        } finally { context.unregisterReceiver(receiver) }
    }

    /** One fixed line per step. A failure keeps only its class name, never a message. */
    private fun report(step: String, action: () -> String) {
        val result = try { action() } catch (failure: Throwable) { "threw:${failure.javaClass.name}" }
        Log.i(TAG, "$step=$result")
    }

    private companion object {
        const val TAG = "CCMR8Push"
        const val INSTANCE = "r8-smoke"
        /** Longer than the distributor's own 10 s answer limit plus its three 1 s bind retries. */
        const val REGISTRATION_WAIT_SECONDS = 30L
        const val MESSAGE = "When I grow up, I want to be a watermelon"
        const val AUTH = "BTBZMqHH6r4Tts7J_aSIgg"
        const val RECEIVER_PRIVATE = "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94"
        const val RECEIVER_PUBLIC =
            "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"
        const val SENDER_PUBLIC =
            "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8"
        const val SEALED = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6Tl" +
            "zAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN"
    }
}
