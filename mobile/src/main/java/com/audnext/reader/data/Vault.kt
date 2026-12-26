package com.audnext.reader.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.audnext.reader.core.digest
import com.audnext.reader.core.json
import com.audnext.reader.domain.Site
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class Profile(
    val siteUrl: String,
    val site: Site,
    val username: String,
    val deviceId: String,
    val userId: String,
    val ca: String? = null,
) {
    val id: String
        get() = "$siteUrl\n$userId\n$deviceId".digest()
}

// A later password login can reclaim this device's downloads and queued events. Use the
// exact name because a site may have two accounts differing only in case.
internal fun deviceKey(origin: String, username: String) =
    "device." + "$origin\n${username.trim()}".digest()

/** Persist both rotating tokens in one authenticated blob. No passwords or private keys on disk. */
@Singleton
class Vault @Inject constructor(@ApplicationContext context: Context) {
    private val storage = context.getSharedPreferences("connections", Context.MODE_PRIVATE)
    private val keyName = "audnext.credentials"
    private val key: SecretKey by lazy {
        androidKeys().getKey(keyName, null) as? SecretKey
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                                keyName,
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            .build()
                    )
                }
                .generateKey()
    }

    private fun seal(id: String, tokens: Tokens): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(id.toByteArray())
        val bytes = cipher.doFinal(json.encodeToString(tokens).toByteArray())
        return Base64.getEncoder().encodeToString(cipher.iv + bytes)
    }

    @Synchronized
    fun load(id: String): Tokens? {
        val sealed = storage.getString("site_session.$id", null) ?: return null
        return try {
            val bytes = Base64.getDecoder().decode(sealed)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            cipher.updateAAD(id.toByteArray())
            json.decodeFromString<Tokens>(String(cipher.doFinal(bytes, 12, bytes.size - 12)))
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    // Login and token changes are only acknowledged after durable storage succeeds. All
    // callers run on an IO dispatcher (or an OkHttp worker), under this vault's monitor.
    private inline fun persist(
        message: String,
        change: android.content.SharedPreferences.Editor.() -> Unit,
    ) {
        val update = storage.edit()
        update.change()
        check(update.commit()) { message }
    }

    @Synchronized
    fun activate(profile: Profile, tokens: Tokens) {
        check(tokens.matchesSite(profile.siteUrl))
        check(tokens.device.deviceId == profile.deviceId && tokens.userId == profile.userId)
        val id = profile.id
        persist("保存设备登录状态失败") {
            remove("auth.$id")
            remove(deviceKey(profile.siteUrl, profile.username))
            putString("current", id)
            putString("profile.$id", json.encodeToString(profile))
            putString("site_session.$id", seal(id, tokens))
            putLong("seen.$id", System.currentTimeMillis())
        }
    }

    @Synchronized
    fun replace(id: String, old: Tokens, tokens: Tokens) {
        check(tokens.siteOrigin?.let(old::matchesSite) == true)
        check(old.userId == tokens.userId && old.device.deviceId == tokens.device.deviceId)
        check(load(id)?.refreshToken == old.refreshToken) { "登录信息已更新" }
        persist("无法保存登录状态") { putString("site_session.$id", seal(id, tokens)) }
    }

    /**
     * A bearer-only login cannot be used as a website session. Keep the saved profile and device ID
     * so the next password login reuses the same device.
     */
    fun needsSiteSignIn(id: String): Boolean = storage.contains("auth.$id") && !hasLogin(id)

    fun activeId(): String? = storage.getString("current", null)

    fun hasLogin(id: String): Boolean = storage.contains("site_session.$id")

    internal fun savedDeviceId(origin: String, username: String): String? =
        storage.getString(deviceKey(origin, username), null)

    fun profiles(): List<Profile> =
        storage.all.keys
            .filter { it.startsWith("profile.") }
            .mapNotNull { name ->
                runCatching { json.decodeFromString<Profile>(storage.getString(name, null)!!) }
                    .getOrNull()
            }
            .sortedByDescending { storage.getLong("seen.${it.id}", 0) }

    @Synchronized
    internal fun removeProfile(profile: Profile) {
        val id = profile.id
        persist("未能删除本机账号记录") {
            remove("profile.$id")
            remove("seen.$id")
            remove("auth.$id")
            remove("site_session.$id")
            if (activeId() == id) remove("current")
            putString(deviceKey(profile.siteUrl, profile.username), profile.deviceId)
        }
    }

    @Synchronized
    fun forgetLogin(id: String, auth: Tokens? = null) {
        if (auth != null && load(id)?.refreshToken != auth.refreshToken) return
        persist("未能清除本机登录状态") {
            remove("site_session.$id")
            remove("auth.$id")
            if (activeId() == id) remove("current")
        }
    }

    @Synchronized
    fun deactivate() {
        persist("无法更新当前账号") { remove("current") }
    }
}
