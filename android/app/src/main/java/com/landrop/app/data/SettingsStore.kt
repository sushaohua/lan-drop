package com.landrop.app.data

import android.content.Context
import android.os.Build
import com.landrop.app.model.ClipboardMessage
import com.landrop.app.model.PairedServer
import com.landrop.app.model.TransferHistoryItem
import org.json.JSONArray
import java.util.UUID

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("landrop_prefs", Context.MODE_PRIVATE)

    fun getDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    fun getDeviceName(): String {
        val saved = prefs.getString(KEY_DEVICE_NAME, null)
        if (!saved.isNullOrBlank()) return saved
        val model = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { !it.isNullOrBlank() }
            .joinToString(" ")
            .trim()
            .ifBlank { "Android 手机" }
        return model
    }

    fun setDeviceName(name: String) {
        prefs.edit().putString(KEY_DEVICE_NAME, name.trim()).apply()
    }

    fun isAutoAccept(): Boolean = prefs.getBoolean(KEY_AUTO_ACCEPT, false)

    fun setAutoAccept(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ACCEPT, enabled).apply()
    }

    fun getSaveTreeUri(): String? = prefs.getString(KEY_SAVE_TREE_URI, null)

    fun setSaveTreeUri(uriString: String?) {
        prefs.edit().putString(KEY_SAVE_TREE_URI, uriString).apply()
    }

    fun isDarkTheme(): Boolean = prefs.getBoolean(KEY_DARK_THEME, false)

    fun setDarkTheme(dark: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_THEME, dark).apply()
    }

    fun getPairedServers(): List<PairedServer> {
        val raw = prefs.getString(KEY_PAIRED_SERVERS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { PairedServer.fromJson(it) }
            }.sortedByDescending { it.lastConnectedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun upsertPairedServer(server: PairedServer): List<PairedServer> {
        val list = getPairedServers()
            .filterNot { it.serverDeviceId == server.serverDeviceId && it.serverDeviceId.isNotBlank() }
            .toMutableList()
        list.add(0, server)
        savePairedServers(list)
        return list
    }

    fun removePairedServer(serverDeviceId: String): List<PairedServer> {
        val list = getPairedServers().filterNot { it.serverDeviceId == serverDeviceId }
        savePairedServers(list)
        return list
    }

    private fun savePairedServers(list: List<PairedServer>) {
        val arr = JSONArray()
        list.take(20).forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_PAIRED_SERVERS, arr.toString()).apply()
    }

    fun getHistory(): List<TransferHistoryItem> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { TransferHistoryItem.fromJson(it) }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addHistory(item: TransferHistoryItem): List<TransferHistoryItem> {
        val list = getHistory().toMutableList()
        list.add(0, item)
        val trimmed = list.take(300)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
        return trimmed
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    fun getMessages(): List<ClipboardMessage> {
        val raw = prefs.getString(KEY_MESSAGES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { ClipboardMessage.fromJson(it) }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addMessage(message: ClipboardMessage): List<ClipboardMessage> {
        val existing = getMessages().filterNot { it.id == message.id && message.id.isNotBlank() }
        val updated = (listOf(message) + existing).take(200)
        val arr = JSONArray()
        updated.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_MESSAGES, arr.toString()).apply()
        return updated
    }

    fun clearMessages() {
        prefs.edit().remove(KEY_MESSAGES).apply()
    }

    companion object {
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_AUTO_ACCEPT = "auto_accept"
        private const val KEY_SAVE_TREE_URI = "save_tree_uri"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_PAIRED_SERVERS = "paired_servers"
        private const val KEY_HISTORY = "transfer_history"
        private const val KEY_MESSAGES = "clipboard_messages"
    }
}
