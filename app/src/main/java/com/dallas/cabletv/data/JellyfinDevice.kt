package com.dallas.cabletv.data

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings as AndroidSettings
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Who this install says it is when it talks to Jellyfin. The server keeps one sign in per user and
 * device, and signing in again with the same device ends the earlier one, so every TV and phone
 * needs its own [id]. [install] runs before anything talks to the server.
 */
object JellyfinDevice {
    @Volatile
    var id: String = "cabletv-android"
        private set

    @Volatile
    private var name: String = "Android"

    /** The part of the Authorization header that names the app and this device. */
    val auth: String get() = jellyfinAuth(name, id)

    @SuppressLint("HardwareIds")
    fun install(context: Context) {
        // Android gives each app its own value on each device, and it survives a reinstall.
        runCatching { AndroidSettings.Secure.getString(context.contentResolver, AndroidSettings.Secure.ANDROID_ID) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { id = jellyfinDeviceId(it) }
        name = tvDeviceName(context)
    }
}

/** A device id for the server made from Android's, which is hashed so that it is not handed out. */
internal fun jellyfinDeviceId(androidId: String): String {
    val hash = MessageDigest.getInstance("SHA-256").digest("cabletv:$androidId".toByteArray())
    return "cabletv-" + hash.take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/** The server decodes each value, which lets a name hold quotes, commas and accents. */
internal fun jellyfinAuth(name: String, id: String): String {
    val device = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    return "MediaBrowser Client=\"CableTV\", Device=\"$device\", DeviceId=\"$id\", Version=\"1.0\""
}
