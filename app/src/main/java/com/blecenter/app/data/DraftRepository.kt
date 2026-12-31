package com.blecenter.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.draftDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "blecenter_drafts"
)

/**
 * Dedicated persistent draft store (strictly excluded from system backup rules and business JSON export).
 * Every editor modal/sheet/form persists unsaved edits under an isolated key (e.g. "item_new", "item_<id>",
 * "space_new", "space_<id>", "tts_alarm", "tts_case", "trusted_wifi_input") so backing out, swipe-dismissing,
 * or process death never loses user input.
 */
class DraftRepository(private val context: Context) {

    suspend fun saveDraft(draftKey: String, jsonPayload: String) {
        val prefKey = stringPreferencesKey("draft_$draftKey")
        context.draftDataStore.edit { prefs ->
            prefs[prefKey] = jsonPayload
        }
    }

    suspend fun loadDraft(draftKey: String): String? {
        val prefKey = stringPreferencesKey("draft_$draftKey")
        return context.draftDataStore.data.first()[prefKey]?.takeIf { it.isNotBlank() }
    }

    suspend fun clearDraft(draftKey: String) {
        val prefKey = stringPreferencesKey("draft_$draftKey")
        context.draftDataStore.edit { prefs ->
            prefs.remove(prefKey)
        }
    }
}
