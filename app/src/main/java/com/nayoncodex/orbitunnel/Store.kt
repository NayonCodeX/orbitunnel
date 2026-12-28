package com.nayoncodex.orbitunnel

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM encryption with an Android KeyStore key (passwords never stored plain). */
object CryptoBox {
    private const val ALIAS = "orbitunnel_master_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty() || !stored.contains(":")) return ""
        return try {
            val parts = stored.split(":", limit = 2)
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val data = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }
}

class Prefs(context: Context) {
    private val prefs = context.getSharedPreferences("orbitunnel", Context.MODE_PRIVATE)

    var selectedServerId: String
        get() = prefs.getString("selected_server", "") ?: ""
        set(value) = prefs.edit().putString("selected_server", value).apply()

    var autoReconnect: Boolean
        get() = prefs.getBoolean("auto_reconnect", true)
        set(value) = prefs.edit().putBoolean("auto_reconnect", value).apply()

    var socksPort: Int
        get() = prefs.getInt("socks_port", 1080).coerceIn(1024, 65535)
        set(value) = prefs.edit().putInt("socks_port", value.coerceIn(1024, 65535)).apply()

    var customDns: String
        get() = prefs.getString("custom_dns", "") ?: ""
        set(value) = prefs.edit().putString("custom_dns", value.trim()).apply()

    var themeMode: String
        get() = prefs.getString("theme_mode", "dark") ?: "dark"
        set(value) = prefs.edit().putString("theme_mode", value).apply()

    var connectTimeoutSec: Int
        get() = prefs.getInt("connect_timeout_sec", 20).coerceIn(5, 60)
        set(value) = prefs.edit().putInt("connect_timeout_sec", value.coerceIn(5, 60)).apply()

    var secureScreen: Boolean
        get() = prefs.getBoolean("secure_screen", false)
        set(value) = prefs.edit().putBoolean("secure_screen", value).apply()

    var lastUpdateCheck: Long
        get() = prefs.getLong("last_update_check", 0L)
        set(value) = prefs.edit().putLong("last_update_check", value).apply()

    fun hostFingerprint(host: String, port: Int): String =
        prefs.getString("fp_${host.lowercase()}_$port", "") ?: ""

    fun saveHostFingerprint(host: String, port: Int, fingerprint: String) {
        prefs.edit().putString("fp_${host.lowercase()}_$port", fingerprint).apply()
    }
}

/** Server list persisted as JSON; passwords AES-GCM encrypted at rest. */
class ServerStore(context: Context) {
    private val prefs = context.getSharedPreferences("orbitunnel_servers", Context.MODE_PRIVATE)

    fun load(): List<ServerConfig> {
        val raw = prefs.getString("servers", "") ?: ""
        if (raw.isBlank()) return emptyList()
        return Logic.serversFromJson(raw).map { it.copy(password = CryptoBox.decrypt(it.password)) }
    }

    fun save(servers: List<ServerConfig>) {
        val encrypted = servers.map { it.copy(password = CryptoBox.encrypt(it.password)) }
        prefs.edit().putString("servers", Logic.serversToJson(encrypted, includePasswords = true)).apply()
    }
}

/** In-memory ring-buffer log (also shown in the Logs tab). */
object LogStore {
    private const val MAX_LINES = 500
    private val lines = ArrayDeque<String>()
    private val listeners = mutableSetOf<() -> Unit>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(message: String) {
        val stamp = timeFormat.format(Date())
        lines.addLast("[$stamp] ${Logic.redactSecrets(message)}")
        while (lines.size > MAX_LINES) lines.removeFirst()
        listeners.toList().forEach { it() }
    }

    @Synchronized
    fun all(): List<String> = lines.toList()

    @Synchronized
    fun clear() {
        lines.clear()
        listeners.toList().forEach { it() }
    }

    @Synchronized
    fun addListener(listener: () -> Unit) { listeners.add(listener) }

    @Synchronized
    fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
}

/** Connection history (newest last, capped at 50). */
class HistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("orbitunnel_history", Context.MODE_PRIVATE)

    fun load(): List<Logic.HistoryEntry> =
        Logic.historyFromText(prefs.getString("entries", "") ?: "")

    fun add(serverName: String, result: String) {
        val entries = load() + Logic.HistoryEntry(System.currentTimeMillis(), serverName, result)
        prefs.edit().putString("entries", Logic.historyToText(entries)).apply()
    }

    fun clear() = prefs.edit().remove("entries").apply()
}
