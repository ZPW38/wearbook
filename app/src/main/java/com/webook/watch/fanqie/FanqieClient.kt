package com.webook.watch.fanqie

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 番茄小说 App 端接口客户端（自用）。
 *
 * 整条链路（由 Python 原型实测跑通）：
 *   1. device_register   → 拿到 device_id / install_id
 *   2. crypt/registerkey → 用主密钥解出 16 字节 secret_key（之后解密章节正文用）
 *   3. 带 X-Khronos/X-Ladon/X-Helios/X-Argus 签名：
 *        搜书   /reading/bookapi/search/tab/v
 *        目录   /reading/bookapi/directory/directory_detail/v   （App 端；详见 fetchDirectory）
 *        正文   /reading/reader/full/v  (单章) 或 batch_full/v (批量)
 *   4. 正文 content = base64(IV + AES-CBC(gzip(xhtml)))，用 secret_key 解
 *
 * ⚠️ 签名常量/算法属于"随上游演进"的东西（README 也写了密钥会轮换）。
 *    失效时先看 FqSign 的常量；如果换了算法要改 FqSign。
 */
object FanqieClient {

    /**
     * 正文取不到：batch_full / full 返回 200 + code=0，但内容全是
     * `content="Invalid"`、`crypt_status=2`。
     *
     * 实测（2026-12-25）：**同一个 device_id 重新调 registerkey 换一把 secret_key，
     * 同一章立刻恢复**（crypt_status=0、正文可解密）。所以这不是设备被风控、
     * 也不是接口改版 —— 是本地缓存的 secret_key 过期（服务端 keyver 轮换）。
     * 调用方应重新 registerkey 后重试一次，不要清数据、也不要换设备。
     */
    class SecretKeyExpiredException(message: String) : RuntimeException(message)

    private const val HOST_API = "api5-normal-sinfonlinec.fqnovel.com"
    private const val HOST_REG = "log.snssdk.com"
    private const val HOST_READ = "reading.snssdk.com"

    private const val UA_REG =
        "com.dragon.read/73733 (Linux; U; Android 12; zh_CN; P30; Build/S643.217451.03386707;tt-ok/3.12.13.4-tiktok)"
    private const val UA_APP =
        "com.dragon.read/73733 (Linux; U; Android 12; zh_CN; P30; Build/S643.217451.03386707;tt-ok/3.12.13.4-tiktok)"

    private const val VERSION_CODE = "73733"
    private const val VERSION_NAME = "7.3.7.33"
    private const val DEVICE_TYPE = "P30"
    private const val DEVICE_BRAND = "HUAWEI"
    private const val CHANNEL = "43536163a"
    private const val OS_VERSION = "12"
    private const val OS_API = "31"
    private const val RESOLUTION = "1280*720"
    private const val DPI = "240"
    private const val ABI = "arm64-v8a"
    private const val ROM_VERSION = "S643.217451.03386707"

    // ---------------- 设备身份 ----------------

    data class Device(
        val deviceId: String,
        val installId: String,
        val cdid: String,
        val openudid: String,
        val clientudid: String,
        val secretKey: String = ""
    ) {
        fun toJson(): String = JSONObject().apply {
            put("device_id", deviceId); put("install_id", installId)
            put("cdid", cdid); put("openudid", openudid)
            put("clientudid", clientudid); put("secret_key", secretKey)
        }.toString()

        companion object {
            fun fromJson(s: String): Device? = runCatching {
                val o = JSONObject(s)
                Device(
                    o.getString("device_id"), o.getString("install_id"),
                    o.optString("cdid"), o.optString("openudid"), o.optString("clientudid"),
                    o.optString("secret_key")
                )
            }.getOrNull()
        }
    }

    /** 设备身份存在 filesDir/fanqie/device.json，首次自动注册。 */
    private fun deviceFile(dir: File) = File(dir, "device.json")

    @Synchronized
    fun getDevice(dir: File, forceNew: Boolean = false): Device {
        dir.mkdirs()
        if (!forceNew) {
            val f = deviceFile(dir)
            if (f.exists()) {
                Device.fromJson(f.readText())?.takeIf { it.deviceId.isNotEmpty() && it.secretKey.isNotEmpty() }?.let { return it }
            }
        }
        val dev = register(dir)
        deviceFile(dir).writeText(dev.toJson())
        return dev
    }

    /**
     * secret_key 过期（服务端 keyver 轮换）时用同一个 device_id 重新换一把 key。
     *
     * **不换 device_id**：换设备没用（实测新设备一样拿不到），只会白白丢历史。
     * 换完写回 device.json，后续请求直接用新 key。
     *
     * @return 刷新后的设备；失败时抛出（调用方按普通网络错误处理）
     */
    @Synchronized
    fun refreshSecretKey(dir: File, dev: Device): Device {
        dir.mkdirs()
        val fresh = dev.copy(secretKey = registerKey(dev))
        if (fresh.secretKey.isEmpty()) throw RuntimeException("重新获取密钥失败（registerkey 返回空）")
        deviceFile(dir).writeText(fresh.toJson())
        return fresh
    }

    private fun randomHex(n: Int): String {
        val b = ByteArray(n); java.security.SecureRandom().nextBytes(b)
        return FqSign.toHexLower(b)
    }

    private fun urlEnc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun http(method: String, host: String, path: String, headers: Map<String, String>, body: ByteArray? = null, timeoutMs: Int = 30000): Pair<Int, ByteArray> =
        httpUrl(method, "https://$host$path", headers, body, timeoutMs)

    /** 与 [http] 相同，但直接请求一个完整 URL（备用正文源用）。 */
    private fun httpUrl(method: String, url: String, headers: Map<String, String>, body: ByteArray? = null, timeoutMs: Int = 30000): Pair<Int, ByteArray> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = false
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (body != null) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body) }
        }
        val code = conn.responseCode
        val data = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
        conn.disconnect()
        return code to data
    }

    /** 注册设备，返回带 secretKey 的 Device。 */
    fun register(dir: File): Device {
        val now = System.currentTimeMillis()
        val cdid = UUID.randomUUID().toString()
        val openudid = randomHex(8)
        val clientudid = UUID.randomUUID().toString()

        val qs = "ac=wifi&channel=$CHANNEL&aid=1967&app_name=novelapp&version_code=$VERSION_CODE" +
            "&version_name=$VERSION_NAME&device_platform=android&ssmix=a&device_type=$DEVICE_TYPE" +
            "&device_brand=$DEVICE_BRAND&language=zh&os_api=$OS_API&os_version=$OS_VERSION" +
            "&openudid=$openudid&manifest_version_code=$VERSION_CODE&resolution=$RESOLUTION&dpi=$DPI" +
            "&update_version_code=$VERSION_CODE&_rticket=$now&cdid=$cdid"

        val body = JSONObject().apply {
            put("magic_tag", "ss_app_log")
            put("header", JSONObject().apply {
                put("display_name", "番茄小说"); put("update_version_code", 73733)
                put("manifest_version_code", 73733); put("aid", 1967); put("channel", CHANNEL)
                put("package", "com.dragon.read"); put("app_version", VERSION_NAME)
                put("version_code", 73733); put("sdk_version", "3.7.2.cn"); put("os", "Android")
                put("os_version", OS_VERSION); put("os_api", 31); put("device_model", DEVICE_TYPE)
                put("device_brand", DEVICE_BRAND); put("device_manufacturer", DEVICE_BRAND)
                put("cpu_abi", ABI); put("density_dpi", 240); put("resolution", "1280x720")
                put("language", "zh"); put("timezone", 8); put("access", "wifi"); put("not_request_sender", 0)
                put("rom_version", ROM_VERSION); put("cdid", cdid); put("openudid", openudid)
                put("clientudid", clientudid); put("region", "CN"); put("tz_name", "Asia/Shanghai")
                put("tz_offset", 28800); put("sim_region", "cn"); put("req_id", UUID.randomUUID().toString())
                put("apk_first_install_time", now - 86400000L); put("is_system_app", 0); put("sdk_flavor", "china")
            })
            put("_gen_time", now)
        }.toString().toByteArray(Charsets.UTF_8)

        val (code, data) = http(
            "POST", HOST_REG, "/service/2/device_register/?$qs",
            mapOf(
                "Content-Type" to "application/json; charset=utf-8",
                "User-Agent" to UA_REG,
                "Accept-Encoding" to "identity"
            ), body
        )
        if (code != 200) throw RuntimeException("设备注册失败 HTTP $code")
        val v = JSONObject(String(data, Charsets.UTF_8))
        val did = v.optString("device_id_str").ifEmpty { v.opt("device_id")?.toString() ?: "" }
        val iid = v.optString("install_id_str").ifEmpty { v.opt("install_id")?.toString() ?: "" }
        if (did.isEmpty() || did == "0") throw RuntimeException("设备注册被拒：${String(data, Charsets.UTF_8).take(120)}")

        val basic = Device(did, iid, cdid, openudid, clientudid)
        val secret = registerKey(basic)
        return basic.copy(secretKey = secret)
    }

    /**
     * 签名的 GET 请求。参数列表会按原样拼成 query（不做 URL 编码，直接拼，
     * 与参考实现一致——它们用 & 拼接字符串，签名也是对同一字符串算的）。
     */
    private fun signedGet(dev: Device, host: String, path: String, extra: List<Pair<String, String>>): ByteArray =
        signedGetUrl(dev, "https://$host$path", extra)

    /**
     * 与 [signedGet] 同一套签名参数/请求头，但请求 [url] 指定的完整地址。
     * 只给备用正文源用：备用端点按约定与官方 batch_full 同协议，X-Argus 等签名照常带上。
     */
    private fun signedGetUrl(dev: Device, url: String, extra: List<Pair<String, String>>): ByteArray {
        val tsMs = System.currentTimeMillis()
        val tsSec = tsMs / 1000
        val params = ArrayList<Pair<String, String>>().apply {
            add("iid" to dev.installId); add("device_id" to dev.deviceId); add("ac" to "wifi")
            add("channel" to CHANNEL); add("aid" to "1967"); add("app_name" to "novelapp")
            add("version_code" to VERSION_CODE); add("version_name" to VERSION_NAME)
            add("device_platform" to "android"); add("os" to "android"); add("ssmix" to "a")
            add("device_type" to DEVICE_TYPE); add("device_brand" to DEVICE_BRAND); add("language" to "zh")
            add("os_api" to OS_API); add("os_version" to OS_VERSION)
            add("manifest_version_code" to VERSION_CODE); add("resolution" to RESOLUTION)
            add("dpi" to DPI); add("update_version_code" to VERSION_CODE)
            add("host_abi" to ABI); add("cdid" to dev.cdid); add("openudid" to dev.openudid)
            add("_rticket" to tsMs.toString())
            addAll(extra)
        }
        val qs = params.joinToString("&") { "${urlEnc(it.first)}=${urlEnc(it.second)}" }
        val headers = mapOf(
            "User-Agent" to UA_APP,
            "Accept" to "application/json; charset=utf-8",
            "Accept-Encoding" to "identity",
            "sdk-version" to "2",
            "passport-sdk-version" to "50564",
            "lc" to "101",
            "X-Ss-Req-Ticket" to tsMs.toString(),
            "x-reading-request" to "$tsMs-${randomHex(4)}",
            "Cookie" to "store-region=cn-zj; store-region-src=did; install_id=${dev.installId}",
            "X-Khronos" to tsSec.toString(),
            "X-Ladon" to FqSign.encryptLadon(tsSec, random4()),
            "X-Helios" to FqSign.encryptLadon(tsSec, random4()),
            "X-Argus" to FqSign.encryptArgus(qs, tsSec, dev.deviceId, VERSION_NAME, DEVICE_TYPE, OS_VERSION, java.util.Random().nextInt(0x7fffffff))
        )
        val (code, data) = httpUrl("GET", url + "?" + qs, headers)
        if (code != 200) throw RuntimeException("请求失败 HTTP $code: ${runCatching { URL(url).path }.getOrDefault(url)}")
        return data
    }

    private fun random4(): ByteArray = ByteArray(4).also { java.security.SecureRandom().nextBytes(it) }

    /** 用 device_id 换 secret_key（registerkey）。 */
    private fun registerKey(dev: Device): String {
        val content = FqCrypto.encryptRegisterKeyRequest(dev.deviceId)
        val parts = listOf(
            "aid=1967", "app_name=novelapp", "channel=0", "device_id=${dev.deviceId}",
            "device_platform=android", "iid=${dev.installId}", "os_version=0",
            "version_code=6.1.5.32", "version_name=6.1.5.32"
        ).sorted()
        val paramString = parts.joinToString("&")
        val gz = FqCrypto.gzip(JSONObject().put("content", content).toString().toByteArray(Charsets.UTF_8))
        val tsMs = System.currentTimeMillis()
        val tsSec = tsMs / 1000
        val headers = mapOf(
            "User-Agent" to "com.dragon.read",
            "Content-Encoding" to "gzip",
            "Content-Type" to "application/json",
            "X-Khronos" to tsSec.toString(),
            "X-Ladon" to FqSign.encryptLadon(tsSec, random4()),
            "X-Helios" to FqSign.encryptLadon(tsSec, random4()),
            "X-Argus" to FqSign.encryptArgus(paramString, tsSec, dev.deviceId, VERSION_NAME, DEVICE_TYPE, OS_VERSION, java.util.Random().nextInt(0x7fffffff))
        )
        val (code, data) = http("POST", HOST_READ, "/reading/crypt/registerkey?$paramString", headers, gz)
        if (code != 200) throw RuntimeException("registerkey 失败 HTTP $code")
        val v = JSONObject(String(data, Charsets.UTF_8))
        val key = v.optJSONObject("data")?.optString("key") ?: ""
        if (key.isEmpty()) throw RuntimeException("registerkey 没有返回 key：${String(data, Charsets.UTF_8).take(120)}")
        return FqCrypto.decryptRegisterKey(key)
    }

    // ---------------- 业务接口 ----------------

    data class SearchBook(
        val bookId: String, val name: String, val author: String,
        val abstract_: String, val wordCount: Long, val cover: String,
        /** App 端搜索接口的 serial_count：本书当前章数。0 表示接口没给（未上架/无数据），界面上不硬编「万字」。 */
        val chapterCount: Int = 0,
        /**
         * 是不是番茄上的「听书」条目。
         *
         * 实测（2026-12）：番茄把有声书也放进搜索、甚至排在文字原版前面；
         * 这类条目的正文接口返回的是**语音转写（ASR）文本**，同音错字很多
         * （如「机娘→鸡娘」「改装资格证→改装失证」），不是原版文字。
         * 判据（任一命中）：book_type == "1"；have_stt_resource == true；
         * 作者带「主播：」；source 不是「番茄小说」且像听书来源；read_cnt_text 含「人在听」。
         */
        val isAudio: Boolean = false,
        /** 听书来源名（如「咚听有声」）；文字书为空 */
        val sourceName: String = ""
    )
    data class ChapterRef(val itemId: String, val title: String, val locked: Boolean)
    data class Chapter(val title: String, val xhtml: String) {
        val paragraphs: List<String> get() = parseParagraphs(xhtml)
    }

    /** 搜索书名。返回列表。 */
    fun search(dev: Device, query: String, offset: Int = 0, count: Int = 10): List<SearchBook> {
        val raw = signedGet(dev, HOST_API, "/reading/bookapi/search/tab/v", listOf(
            "query" to query, "tab_name" to "store", "offset" to offset.toString(),
            "count" to count.toString(), "tab_type" to "1", "search_source" to "1",
            "query_type" to "0", "passback" to "0"
        ))
        return parseSearchBooks(String(raw, Charsets.UTF_8))
    }

    /** 解析搜索响应（纯函数，便于单测）。 */
    fun parseSearchBooks(json: String): List<SearchBook> {
        val root = JSONObject(json)
        val out = ArrayList<SearchBook>()
        // 去重：同一个 bookId 可能在不同 tab / cell 里重复出现
        val seen = HashSet<String>()
        val tabs = root.optJSONArray("search_tabs") ?: return out
        for (t in 0 until tabs.length()) {
            val data = tabs.getJSONObject(t).optJSONArray("data") ?: continue
            for (i in 0 until data.length()) {
                val cell = data.getJSONObject(i)
                val books = cell.optJSONArray("book_data") ?: continue
                for (b in 0 until books.length()) {
                    val o = books.getJSONObject(b)
                    val id = o.optString("book_id")
                    if (id.isEmpty() || !seen.add(id)) continue
                    val bookType = o.optString("book_type")
                    val src = o.optString("source")
                    val listenText = o.optString("read_cnt_text")
                    val isAudio = bookType == "1" ||
                        o.optBoolean("have_stt_resource", false) ||
                        o.optString("author").contains("主播：") ||
                        listenText.contains("人在听") ||
                        (src.isNotEmpty() && src != "番茄小说" && src != "原创")
                    out.add(SearchBook(
                        id, o.optString("book_name"), o.optString("author"),
                        o.optString("abstract"), o.optLong("word_number"), o.optString("thumb_url"),
                        // 以前取 word_count：App 接口里没有这个字段，永远 0 —— 界面就全显示「0 万字」。
                        // 真正有的是 word_number（字数）和 serial_count（章数）；界面只展示章数。
                        chapterCount = o.optInt("serial_count", 0),
                        isAudio = isAudio,
                        sourceName = if (isAudio) src.ifEmpty { "听书" } else ""
                    ))
                }
            }
        }
        // 听书（语音转写）版永远排在文字书后面，避免用户误点排在第一的转写版
        return out.sortedBy { if (it.isAudio) 1 else 0 }   // sortedBy 是稳定排序，文字书之间保持原顺序
    }

    /**
     * 目录响应里的 `data.book_info` 是否表明这是「听书（语音转写）」条目。
     *
     * 实测（2026-12）：听书条目 book_type = "1"、have_stt_resource = "true"、
     * source 是听书平台（如「咚听有声」）；文字原版 book_type = "0"、source = "番茄小说"。
     */
    fun isAudioBookInfo(info: JSONObject?): Boolean {
        if (info == null) return false
        val type = info.optString("book_type")
        val src = info.optString("source")
        val stt = info.optString("have_stt_resource")
        if (type == "1") return true
        if (stt == "true" || info.optBoolean("have_stt_resource", false)) return true
        if (info.optString("author").contains("主播：")) return true
        if (src.isNotEmpty() && src != "番茄小说" && src != "原创") return true
        return false
    }

    /**
     * 拉目录（章节列表）。
     *
     * 实测（2026-12）：App 端可用的是 `/reading/bookapi/directory/all_items/v`，
     * 返回的 data 里有 `allItemIds` 与 `chapterListWithVolume`（4000+ 章约 1.9MB）。
     * 而 `directory_detail/v` 是 404 —— 那是网页端旧路径，别再用。
     */
    fun fetchDirectory(dev: Device, bookId: String): List<ChapterRef> {
        return fetchDirectoryInfo(dev, bookId).first
    }

    /**
     * 同 [fetchDirectory]，但同时返回目录响应里的 `book_info`（可能为 null），
     * 用于在从历史记录 / 书架在线更新进入时也能看出这本书是不是听书（转写）版。
     */
    fun fetchDirectoryInfo(dev: Device, bookId: String): Pair<List<ChapterRef>, JSONObject?> {
        val out = ArrayList<ChapterRef>()
        var bookInfo: JSONObject? = null
        val raw = try {
            signedGet(dev, HOST_API, "/reading/bookapi/directory/all_items/v", listOf(
                "book_id" to bookId
            ))
        } catch (e: Throwable) { ByteArray(0) }
        if (raw.isNotEmpty()) {
            val root = runCatching { JSONObject(String(raw, Charsets.UTF_8)) }.getOrNull()
            val data = root?.optJSONObject("data")
            bookInfo = data?.optJSONObject("book_info")
            val vols = data?.optJSONArray("chapterListWithVolume")
            if (vols != null) {
                for (v in 0 until vols.length()) {
                    val vol = vols.optJSONArray(v) ?: continue
                    for (i in 0 until vol.length()) {
                        val o = vol.getJSONObject(i)
                        out.add(ChapterRef(o.optString("itemId"), o.optString("title"), o.optBoolean("isChapterLock")))
                    }
                }
            }
            if (out.isEmpty()) {
                // 只有 id 列表时，标题先留空（下载后用正文接口返回的 title 补）
                val ids = data?.optJSONArray("allItemIds")
                if (ids != null) for (i in 0 until ids.length()) {
                    out.add(ChapterRef(ids.optString(i), "", false))
                }
            }
        }
        if (out.isNotEmpty()) return Pair(out, bookInfo)
        // 兜底：网页端目录（无需签名）
        val (code, data) = http("GET", "fanqienovel.com", "/api/reader/directory/detail?bookId=$bookId",
            mapOf("User-Agent" to UA_REG, "Referer" to "https://fanqienovel.com/", "Accept" to "application/json"))
        if (code != 200) return Pair(out, bookInfo)
        val root = runCatching { JSONObject(String(data, Charsets.UTF_8)) }.getOrNull() ?: return Pair(out, bookInfo)
        val dataObj = root.optJSONObject("data") ?: return Pair(out, bookInfo)
        val vols = dataObj.optJSONArray("chapterListWithVolume") ?: return Pair(out, bookInfo)
        for (v in 0 until vols.length()) {
            val vol = vols.optJSONArray(v) ?: continue
            for (i in 0 until vol.length()) {
                val o = vol.getJSONObject(i)
                out.add(ChapterRef(o.optString("itemId"), o.optString("title"), o.optBoolean("isChapterLock")))
            }
        }
        return Pair(out, bookInfo)
    }

    /** 取一章正文（解密后的 XHTML 字符串）。 */
    fun fetchChapter(dev: Device, itemId: String, bookId: String): Chapter {
        val raw = signedGet(dev, HOST_API, "/reading/reader/full/v", listOf(
            "item_id" to itemId, "book_id" to bookId
        ))
        val text = String(raw, Charsets.UTF_8)
        // 被限流时服务端有时回 200 但正文为空/不是 JSON；给出能看懂的提示，别把
        // org.json 的 "End of input at character 0" 直接扔到界面上
        if (text.isBlank()) throw RuntimeException("接口返回为空（请求过快被限流，稍后再试）")
        val root = try {
            JSONObject(text)
        } catch (e: Throwable) {
            throw RuntimeException("接口返回格式异常（可能被限流）")
        }
        if (root.optInt("code", 0) != 0) throw RuntimeException("接口拒绝：${root.optString("message", "code=${root.optInt("code")}")}")
        val data = root.optJSONObject("data") ?: throw RuntimeException("章节响应缺 data")
        val title = data.optString("title")
        val content = data.optString("content")
        if (content.isEmpty() || content == "Invalid") throw RuntimeException("章节内容无效（可能被锁或接口变了）")
        val xhtml = if (content.startsWith("<")) content else String(FqCrypto.decryptContent(content, dev.secretKey), Charsets.UTF_8)
        return Chapter(title, xhtml)
    }

    /**
     * 单次批量请求最多要多少章。
     *
     * 实测（2026-12-25，2.6 秒间隔 × 3 组）：20、25、30 都能满员，35 只回 30。
     * 取 25 —— 比上限 30 留了余量，又比 20 少 20% 请求数；正好等于
     * [FanqieWorkStore.groupSize] 的默认值 —— 一个落盘组 = 一次请求。
     */
    const val BATCH_SIZE = 25

    /**
     * 批量取一章组（batch_full），**只发一次请求**，组间节流由调用方负责。
     *
     * 返回 itemId → Chapter。只包含请求里、且拿得到内容的章；
     * 缺的章（被限流时服务端会 200 但只给 1 章，甚至空 body）不在结果里，由调用方稍后补。
     *
     * ⚠️ 实测结构：`data` 是**以 itemId 为键的对象**，不是 item_data_list / item_infos。
     * 每个值里是 {content, crypt_status, compress_status, code, ...}。
     *
     * ⚠️ 节奏：间隔 < 0.5s 连发会退化成只回 1 章（不是解析问题）；间隔 ≥ 0.8s 时
     * 16~20 章一组连续发均实测满员。所以这里绝不循环猛拉，调用方每请求一组后要等。
     */
    fun fetchChaptersBatch(dev: Device, bookId: String, itemIds: List<String>): Map<String, Chapter> {
        if (itemIds.isEmpty()) return emptyMap()
        require(itemIds.size <= BATCH_SIZE) { "一组最多 $BATCH_SIZE 章，实际 ${itemIds.size}" }
        val raw = signedGet(dev, HOST_API, "/reading/reader/batch_full/v", listOf(
            "book_id" to bookId, "item_ids" to itemIds.joinToString(","),
            "novel_text_type" to "1", "req_type" to "1"
        ))
        val text = String(raw, Charsets.UTF_8)
        if (isContentUnavailable(text, itemIds)) {
            // secret_key 过期时服务端会回 crypt_status=2 + content="Invalid"，
            // parseBatchResponse 只会把它当缺章跳过，最后表现成「还缺 N 章」并白等 3 轮。
            // 这里抛出去，让调用方重新 registerkey 换 key 后重试。
            throw SecretKeyExpiredException("secret_key 已过期（正文返回 Invalid），需要重新获取密钥")
        }
        return parseBatchResponse(text, itemIds, dev.secretKey)
    }

    /**
     * 备用正文接口（可选，第三方 / 自建的 batch_full 兼容端点）。
     *
     * 只在主源 batch_full 在 refreshSecretKey 之后仍返回 Invalid 时由调用方尝试
     * （见 MainActivity.fetchFanqieToWork）；官方链路的行为完全不依赖它。
     * 请求参数、签名头与官方 batch_full 相同，只是把 host/路径前缀换成
     * [FanqieBackupSource.batchUrl] 拼出来的地址；响应仍按官方结构解析、用官方密钥解密。
     *
     * @throws SecretKeyExpiredException 备用源也回了 Invalid（密钥同样无效，或端点不兼容）
     * @throws RuntimeException 网络错误 / 非 200 / 响应格式或业务码异常
     */
    fun fetchChaptersBatchFromBackup(dev: Device, backupBaseUrl: String, bookId: String, itemIds: List<String>): Map<String, Chapter> {
        if (itemIds.isEmpty()) return emptyMap()
        require(itemIds.size <= BATCH_SIZE) { "一组最多 $BATCH_SIZE 章，实际 ${itemIds.size}" }
        val url = FanqieBackupSource.batchUrl(backupBaseUrl) ?: throw RuntimeException("备用正文源地址为空或无效")
        val raw = signedGetUrl(dev, url, listOf(
            "book_id" to bookId, "item_ids" to itemIds.joinToString(","),
            "novel_text_type" to "1", "req_type" to "1"
        ))
        val text = String(raw, Charsets.UTF_8)
        if (isContentUnavailable(text, itemIds)) {
            throw SecretKeyExpiredException("备用正文源也返回 Invalid（密钥无效或接口不兼容）")
        }
        return parseBatchResponse(text, itemIds, dev.secretKey)
    }

    /**
     * 判断 batch_full 响应是不是「正文整体取不到」而不是普通的限流缺章（纯函数，便于单测）。
     *
     * 判据：code=0、data 里至少回了一个请求内的 item，且所有回了的 item 都是
     * `content="Invalid"`。只回了一部分有效章、其余是 Invalid 的情况不算
     * （可能只是个别章被锁 / 被限流）。
     */
    fun isContentUnavailable(text: String, itemIds: List<String>): Boolean {
        if (text.isBlank()) return false
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return false
        if (root.optInt("code", 0) != 0) return false
        val data = root.optJSONObject("data") ?: return false
        var seen = 0
        for (id in itemIds) {
            val o = data.optJSONObject(id) ?: continue
            seen++
            val content = o.optString("content")
            if (content != "Invalid") return false
        }
        return seen > 0
    }

    /**
     * 解析 batch_full 的响应并解密正文（纯函数，便于单测）。
     *
     * @param itemIds 请求的章号；响应里多出来的、不在请求内的 key 会被忽略
     * @return 只包含「请求了 + 拿到了 + 解密成功 + 有段落」的章；其余视为缺章
     */
    fun parseBatchResponse(text: String, itemIds: List<String>, secretKeyHex: String): Map<String, Chapter> {
        if (text.isBlank()) throw RuntimeException("接口返回为空（请求过快被限流，稍后再试）")
        val root = try {
            JSONObject(text)
        } catch (e: Throwable) {
            throw RuntimeException("接口返回格式异常（可能被限流）")
        }
        if (root.optInt("code", 0) != 0) {
            throw RuntimeException("接口拒绝：${root.optString("message", "code=${root.optInt("code")}")}")
        }
        val data = root.optJSONObject("data") ?: return emptyMap()
        val requested = itemIds.toHashSet()
        val out = LinkedHashMap<String, Chapter>()
        for (k in data.keys()) {
            if (k !in requested) continue
            val o = data.optJSONObject(k) ?: continue
            val content = o.optString("content")
            if (content.isEmpty() || content == "Invalid") continue
            val xhtml = try {
                String(FqCrypto.decryptContent(content, secretKeyHex), Charsets.UTF_8)
            } catch (e: Throwable) {
                // 纯函数里不调用 android.util.Log（JVM 单测里它是会抛异常的 stub）；缺章由调用方统计
                continue
            }
            val ch = Chapter(o.optString("title"), xhtml)
            if (ch.paragraphs.isEmpty()) continue
            out[k] = ch
        }
        return out
    }

    /** 把 App 端 xhtml 拆成段落列表（给 EPUB 用）。 */
    fun parseParagraphs(xhtml: String): List<String> {
        val res = ArrayList<String>()
        val reP = Regex("<p[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)
        for (m in reP.findAll(xhtml)) {
            val t = stripTags(m.groupValues[1]).trim()
            if (t.isNotEmpty()) res.add(t)
        }
        if (res.isEmpty()) {
            val t = stripTags(xhtml).trim()
            if (t.isNotEmpty()) res.add(t)
        }
        return res
    }

    private fun stripTags(s: String): String = s
        .replace(Regex("<blk[^>]*>"), "").replace("</blk>", "")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'")
}
