package com.dallas.cabletv.data.companion.client

import android.content.Context
import com.dallas.cabletv.data.LineupDoc
import com.dallas.cabletv.data.LineupStore
import com.dallas.cabletv.data.Profile
import com.dallas.cabletv.data.ProfileStore
import com.dallas.cabletv.data.Settings
import com.dallas.cabletv.data.SettingsStore
import com.dallas.cabletv.data.UserStateStore
import com.dallas.cabletv.data.companion.server.SyncSource

/** The setup Watch on this phone uses, read from the same stores, so Sync can send it to a TV. */
class PhoneStores(private val context: Context) : SyncSource {
    private val settingsStore = SettingsStore(context)
    private val profileStore = ProfileStore(context)
    private val lineupStore = LineupStore(context)

    override fun settings(): Settings = settingsStore.load()
    override fun profiles(): List<Profile> = profileStore.profiles()
    override fun hiddenFilters(profileId: String): String? = UserStateStore(context, profileId).hiddenFilters()
    override fun favorites(profileId: String): Set<String> = UserStateStore(context, profileId).favorites()
    override fun pinRecord(): String = settingsStore.pinRecord()
    override fun lineup(): LineupDoc = lineupStore.load()
}
