package com.local.touchassistant.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * 配置读写。整份配置序列化成一段 JSON 存进一个 key，读出来是一个不可变 [Config]，
 * 通过 [state] 暴露给悬浮层和设置页，两边看到的永远是同一份快照。
 */
class ConfigStore private constructor(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Config> = _state.asStateFlow()

    val current: Config get() = _state.value

    fun update(block: (Config) -> Config) {
        val next = block(_state.value).sanitized()
        _state.value = next
        runCatching {
            prefs.edit().putString(KEY, next.toJson().toString()).apply()
        }
    }

    private fun load(): Config {
        val raw = prefs.getString(KEY, null) ?: return Config().also { migrate(it) }
        val cfg = runCatching { Config.fromJson(JSONObject(raw)) }.getOrDefault(Config())
        return migrate(cfg)
    }

    /**
     * 一次性迁移：v1.2 及更早版本把「后台任务里隐藏」错做成了「关掉桌面入口」，
     * 结果用户开了开关就从桌面消失了 —— 通知被关掉时等于把自己锁死。
     * 升级上来第一件事就是把桌面图标放回去（真正要隐身得重新主动开，且那条现在有兜底）。
     */
    private fun migrate(cfg: Config): Config {
        if (prefs.getBoolean(KEY_MIGRATED_ICON, false)) return cfg
        val fixed = if (cfg.hideLauncherIcon) cfg.copy(hideLauncherIcon = false) else cfg
        runCatching {
            prefs.edit()
                .putString(KEY, fixed.toJson().toString())
                .putBoolean(KEY_MIGRATED_ICON, true)
                .apply()
        }
        // 包管理器里的组件状态是持久化的，光改配置没用，得真的把 alias enable 回来 ——
        // 这样升级后第一次绑上无障碍（或打开设置页）时，桌面图标就自动回来了
        runCatching { com.local.touchassistant.LauncherIcon.apply(app, fixed.hideLauncherIcon) }
        return fixed
    }

    companion object {
        private const val PREF = "touch_config"
        private const val KEY = "config_json"
        private const val KEY_MIGRATED_ICON = "migrated_launcher_icon"

        @Volatile
        private var instance: ConfigStore? = null

        fun get(context: Context): ConfigStore =
            instance ?: synchronized(this) {
                instance ?: ConfigStore(context).also { instance = it }
            }
    }
}
