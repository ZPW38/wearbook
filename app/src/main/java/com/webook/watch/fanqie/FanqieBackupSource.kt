package com.webook.watch.fanqie

import java.net.URI

/**
 * 备用（第三方 / 自建反代）正文源地址处理。
 *
 * 只做**正文备用**：备用端点只需兼容番茄 App 端的 `batch_full` 接口
 * （同样的 query 参数、同样的签名头，返回同样结构的 `data{itemId: {content, ...}}`），
 * 正文仍用官方 registerkey 拿到的 secret_key 解密。因此界面里填的是一个「基地址」：
 *
 *   填 https://mirror.example.com
 *   → 正文端点 https://mirror.example.com/reading/reader/batch_full/v
 *   填 https://mirror.example.com/fq/   （可带路径前缀 / 端口）
 *   → 正文端点 https://mirror.example.com/fq/reading/reader/batch_full/v
 *   直接粘完整端点 https://mirror.example.com/fq/reading/reader/batch_full/v 也可以（自动拆回基地址）。
 *
 * 留空 = 不配置备用源，完全沿用原来的官方链路。
 * 只接受 http/https，不带 query/fragment/用户信息，避免把地址拼出意料之外的请求。
 */
object FanqieBackupSource {

    /** 与官方 batch_full 对齐的正文路径。 */
    const val BATCH_PATH = "/reading/reader/batch_full/v"

    private val SCHEME_RE = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")

    /**
     * 规范化备用基地址（会抛 [IllegalArgumentException]，message 可直接给用户看）。
     *
     * @return 规范化后的基地址（`scheme://authority/prefix`，无末尾 `/`）；输入空白返回空串（= 关闭备用源）
     */
    fun normalizeBase(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        require(s.none { it.isWhitespace() }) { "地址不能包含空格或换行" }
        val withScheme = when {
            SCHEME_RE.containsMatchIn(s) -> s
            s.startsWith("//") -> "https:$s"
            else -> "https://$s"
        }
        val uri = try {
            URI(withScheme)
        } catch (e: Exception) {
            throw IllegalArgumentException("地址格式不对")
        }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") { "只支持 http:// 或 https:// 地址" }
        require(!uri.rawAuthority.isNullOrEmpty() && !uri.host.isNullOrEmpty()) { "缺少有效的服务器地址" }
        require(uri.rawUserInfo == null) { "地址里不要带用户名或密码" }
        require(uri.rawQuery == null && uri.rawFragment == null) { "地址里不要带 ? 参数或 # 片段" }
        var path = uri.rawPath ?: ""
        while (path.endsWith("/")) path = path.dropLast(1)
        require(!path.contains("..")) { "路径里不能包含 .." }
        require(path.length <= 200) { "路径太长了" }
        // 允许直接粘完整 batch_full 端点：拆回基地址，后面再统一拼上
        if (path.endsWith(BATCH_PATH)) {
            path = path.dropLast(BATCH_PATH.length)
            while (path.endsWith("/")) path = path.dropLast(1)
        }
        return "$scheme://${uri.rawAuthority}$path"
    }

    /**
     * 由配置的基地址得到备用正文接口 URL；未配置或非法返回 null。
     * 纯函数，不抛异常（面板保存时才会用 [normalizeBase] 做严格校验并显示原因）。
     */
    fun batchUrl(base: String): String? {
        val norm = try {
            normalizeBase(base)
        } catch (e: Exception) {
            return null
        }
        if (norm.isEmpty()) return null
        return norm + BATCH_PATH
    }

    fun isConfigured(base: String): Boolean = !base.isBlank() && batchUrl(base) != null
}
