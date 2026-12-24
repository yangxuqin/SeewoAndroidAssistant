package io.github.seewoassistant.auraunlock.data

import android.content.Context

/**
 * 仅保存连接信息。令牌使用应用私有 SharedPreferences 存储，
 * 不做额外加密；v0.1 的威胁模型是“可信局域网 + 本机”。
 */
class AppPrefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("aura_unlock_prefs", Context.MODE_PRIVATE)

    var host: String
        get() = sp.getString(KEY_HOST, "") ?: ""
        set(value) = sp.edit().putString(KEY_HOST, value).apply()

    var port: Int
        get() = sp.getInt(KEY_PORT, DEFAULT_PORT)
        set(value) = sp.edit().putInt(KEY_PORT, value).apply()

    var token: String
        get() = sp.getString(KEY_TOKEN, "") ?: ""
        set(value) = sp.edit().putString(KEY_TOKEN, value).apply()

    companion object {
        const val DEFAULT_PORT = 18923
        private const val KEY_HOST = "host"
        private const val KEY_PORT = "port"
        private const val KEY_TOKEN = "token"
    }
}
