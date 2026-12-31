package com.blecenter.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

private val Context.eventLogDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "blecenter_event_logs"
)

class EventLogRepository(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val keyLogs = stringPreferencesKey("event_logs_v1")
    private val idCounter = AtomicLong(System.currentTimeMillis())

    private val _logs = MutableStateFlow<List<EventLogEntry>>(emptyList())
    val logs: StateFlow<List<EventLogEntry>> = _logs.asStateFlow()

    init {
        scope.launch {
            val raw = runCatching { context.eventLogDataStore.data.first()[keyLogs] }.getOrNull()
            if (!raw.isNullOrBlank()) {
                val parsed = decodeLogs(raw)
                if (parsed.isNotEmpty()) {
                    _logs.value = parsed
                }
            }
        }
    }

    fun add(category: LogCategory, title: String, detail: String = "") {
        val entry = EventLogEntry(
            id = idCounter.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            category = category,
            title = title,
            detail = detail
        )
        val updated = (listOf(entry) + _logs.value).take(MAX_LOGS)
        _logs.value = updated
        persistAsync(updated)
    }

    fun clear() {
        _logs.value = emptyList()
        persistAsync(emptyList())
    }

    private fun persistAsync(list: List<EventLogEntry>) {
        scope.launch {
            runCatching {
                context.eventLogDataStore.edit { prefs ->
                    prefs[keyLogs] = encodeLogs(list)
                }
            }
        }
    }

    private fun encodeLogs(list: List<EventLogEntry>): String {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("ts", e.timestampMs)
                put("cat", e.category.name)
                put("title", e.title)
                put("detail", e.detail)
            })
        }
        return arr.toString()
    }

    private fun decodeLogs(raw: String): List<EventLogEntry> {
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = runCatching { LogCategory.valueOf(o.optString("cat")) }
                        .getOrDefault(LogCategory.KEEPALIVE)
                    add(
                        EventLogEntry(
                            id = o.optLong("id", i.toLong()),
                            timestampMs = o.optLong("ts", 0L),
                            category = cat,
                            title = o.optString("title", ""),
                            detail = o.optString("detail", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val MAX_LOGS = 250
    }
}
