package com.webook.watch.fanqie

import android.content.Context

/**
 * 在线书源的附加持久化（独立 SharedPreferences 文件 `fanqie_extra`，不碰 `wearbook` 主设置）。
 *
 * 存三样东西：
 *   - backup_base：可选备用正文接口的基地址（空 = 不启用，只用官方源）
 *   - last_health：最近一次书源自检的结果（JSON；界面关掉再进还在）
 *   - last_update_check：最近一次「自动检查书架新章」的时间戳（用来节流，避免每次回书架都逐本请求目录）
 */
class FanqieExtraPrefs(ctx: Context) {

    private val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 备用正文基地址（已规范化）；空串 = 未配置。 */
    val backupBaseUrl: String
        get() = sp.getString(KEY_BACKUP, "") ?: ""

    /** 实际请求用的备用正文端点；未配置 / 已损坏返回空串。 */
    val backupEndpoint: String
        get() = FanqieBackupSource.batchUrl(backupBaseUrl) ?: ""

    /**
     * 校验并保存备用基地址；传空串表示关闭备用源。
     * 地址非法时抛 [IllegalArgumentException]，不写盘。返回规范化后的地址。
     */
    fun saveBackupBase(raw: String): String {
        val norm = FanqieBackupSource.normalizeBase(raw)
        sp.edit().putString(KEY_BACKUP, norm).apply()
        return norm
    }

    /** 保存最近一次自检结果（同时刷新 last_check_at）。 */
    fun saveHealthResult(result: FanqieSourceHealth.Result) {
        sp.edit()
            .putString(KEY_HEALTH, result.toJson())
            .putLong(KEY_HEALTH_AT, result.checkedAt)
            .apply()
    }

    /** 读取上次自检结果（损坏 / 没有 → null）。 */
    fun loadHealthResult(): FanqieSourceHealth.Result? {
        val json = sp.getString(KEY_HEALTH, null) ?: return null
        return FanqieSourceHealth.Result.fromJson(json)
    }

    /** 清除自检结果（回显也随之清空）。 */
    fun clearHealthResult() {
        sp.edit().remove(KEY_HEALTH).remove(KEY_HEALTH_AT).apply()
    }

    /** 最近一次自动检查书架新章的时间（0 = 从没检查过）。 */
    var lastUpdateCheckAt: Long
        get() = sp.getLong(KEY_UPDATE_CHECK_AT, 0L)
        set(v) = sp.edit().putLong(KEY_UPDATE_CHECK_AT, v).apply()

    companion object {
        const val PREFS = "fanqie_extra"
        private const val KEY_BACKUP = "backup_base"
        private const val KEY_HEALTH = "last_health"
        private const val KEY_HEALTH_AT = "last_health_at"
        private const val KEY_UPDATE_CHECK_AT = "last_update_check"
    }
}
