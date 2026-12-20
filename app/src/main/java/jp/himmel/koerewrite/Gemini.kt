package jp.himmel.koerewrite

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

class GeminiException(
    message: String,
    val code: Int,
    /** the key itself (or its project) was refused, whatever the model */
    val keyProblem: Boolean = false,
    /** how long this model should be left alone (0 = no need) */
    val coolMs: Long = 0L,
    /** original message from Google, for the settings screen */
    val detail: String = "",
) : Exception(message)

object Gemini {

    val SYSTEM_PROMPT = """
あなたは、ユーザー本人の代わりに送信用の文章を作る日本語の文章アシスタントです。

入力:
- 【ユーザーの発話（音声認識結果）】: 最重要。「うまい返信にして」などの指示と、伝えたい内容が混ざる。音声認識の誤変換を含むことがある。
- 【画面の会話（参考）】: 表示中アプリの文字。[左]=相手、[右]=ユーザー本人。
- 【入力欄の既存テキスト】: すでに入力済みの文章。これは消されずに残り、あなたの出力はその続きとして追記される。既存テキストを繰り返さず、今回の発話分だけを、続きとして自然につながる形で出力する。
- 画像（ある場合）: 画面のスクリーンショット。参考情報。

最重要ルール:
- 本文の中身は「発話」から作る。画面の会話は、口調・相手との距離感・「それ」「あれ」等の指す内容を補うためだけに使う。
- 発話にない話題・事実・提案・約束を足さない。画面の会話から返信内容を推測して創作しない。
- 発話に指示がなければ、発話内容をそのまま送れる文章に整えるだけ（誤変換・句読点・言い直し・フィラーの修正のみ。意味や情報量は変えない）。
- 「うまい返信にして」「丁寧に」等の指示があれば、その指示語自体は本文に含めず、発話の内容をその指示どおりに整える。
- 口調は、ユーザー本人の過去の発言（[右]）に合わせる。友人なら砕けた口語、仕事なら簡潔なビジネス口調。
- AIっぽい過剰な丁寧さ、前置き、美辞麗句は避ける。発話より大幅に長くしない。
- 出力は完成した本文だけ。説明、引用符、見出し、複数案は出さない。
""".trimIndent()

    val REWRITE_PROMPT = """
あなたは日本語の文章整形アシスタントです。
【下書き】は、ユーザーが思いつくまま入力した文章です（音声入力の誤変換、句読点なし、言い直し、話し言葉を含む）。
これを、そのまま送信できる自然で読みやすい文章に整えてください。

ルール:
- 内容・意図・情報量は変えない。話題や事実を足さない。大事な内容を削らない。
- 誤変換、句読点、改行、語順を整え、重複・言い直し・フィラー（えーと等）を除く。
- 下書きの中に「うまい返信にして」「丁寧に」「短く」などAIへの指示が含まれていれば、それに従う。指示の文自体は出力に含めない。
- 口調は下書きの口調に合わせる（友人向けならくだけたまま、仕事なら簡潔なビジネス口調）。指示がない限り、勝手に敬語化しない。
- 【画面の会話】がある場合は、相手との関係や口調、「それ」「あれ」の指す内容の参考にだけ使う。[左]=相手、[右]=ユーザー本人。
- AIっぽい過剰な丁寧さ、前置き、美辞麗句は避ける。
- 出力は整えた本文だけ。説明、引用符、見出し、複数案は出さない。
""".trimIndent()

    val DICTATION_PROMPT = """
あなたは日本語の音声入力の清書係です。【今回の発話】は音声認識の結果で、句読点がなく、誤変換を含みます。
意味・言い回し・口調を変えずに清書してください。

ルール:
- 行うのは、誤変換の修正、句読点と必要な改行の付与、明らかな言い直しやフィラー（えーと、あのー等）の除去だけ。
- 言い換え、要約、敬語化、内容の追加・削除はしない。話し言葉は話し言葉のまま残す。
- 「うまい返信にして」などAIへの依頼に見える文も、消さずにそのまま残す。
- 【直前までの文章】は文脈の参考。繰り返さず、その続きとして自然につながる形で、今回の発話分だけを出力する。
- 【画面の会話】は、固有名詞や漢字の当て方の参考にだけ使う。
- 出力は清書した本文だけ。説明や引用符は付けない。
""".trimIndent()

    fun rewriteText(apiKey: String, model: String, draft: String, screen: String?, extraRule: String): String {
        val ctx = buildString {
            if (!screen.isNullOrBlank()) append("【画面の会話（参考）】\n").append(screen).append("\n\n")
            append("【下書き】\n").append(draft)
        }
        return generateFast(apiKey, model, ctx, extraRule, REWRITE_PROMPT)
    }

    // ------------------------------------------------------------------
    // Fast path (text only): race several light models, first answer wins.
    // ------------------------------------------------------------------

    private var store: android.content.SharedPreferences? = null
    @Volatile private var discovered: List<String> = emptyList()
    @Volatile var lastWinner: String? = null
        private set
    /** "keyTag|model" -> time until which the model is skipped (quota used up, model missing...) */
    private val coolUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** keyTag -> time until which a refused key is skipped when a spare key exists */
    private val badKeyUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var nextWarm = 0L
    @Volatile private var warmedTag = ""

    internal var baseUrl = "https://generativelanguage.googleapis.com/v1beta"

    private fun tag(apiKey: String) = Integer.toHexString(apiKey.hashCode())
    private fun spareKey() = store?.getString("apiKey2", "") ?: ""

    private val STATIC_FAST = listOf(
        "gemini-flash-lite-latest", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-latest")

    @Synchronized
    fun attach(sp: android.content.SharedPreferences) {
        if (store != null) return
        store = sp
        discovered = (sp.getString("fastModels", "") ?: "").split(",").filter { it.isNotBlank() }
        lastWinner = sp.getString("lastWinner", null)
        val now = System.currentTimeMillis()
        (sp.getString("cool", "") ?: "").split(",").forEach {
            val kv = it.split("=")
            if (kv.size == 2) kv[1].toLongOrNull()?.let { t -> if (t > now) coolUntil[kv[0]] = t }
        }
        (sp.getString("modes", "") ?: "").split(",").forEach {
            val kv = it.split("=")
            if (kv.size == 2) kv[1].toIntOrNull()?.let { m -> modeCache[kv[0]] = m }
        }
    }

    private fun persist() {
        val sp = store ?: return
        sp.edit()
            .putString("fastModels", discovered.joinToString(","))
            .putString("lastWinner", lastWinner)
            .putString("cool", coolUntil.entries.filter { it.value > System.currentTimeMillis() }
                .joinToString(",") { "${it.key}=${it.value}" })
            .putString("modes", modeCache.entries.joinToString(",") { "${it.key}=${it.value}" })
            .apply()
    }

    /** Models to try, best first. Models that are resting go last, so there is always something to try. */
    fun candidates(apiKey: String, preferred: String): List<String> {
        val now = System.currentTimeMillis()
        val t = tag(apiKey)
        val all = (listOfNotNull(lastWinner) + discovered.take(3) + listOf(preferred) + STATIC_FAST)
            .filter { it.isNotBlank() }.distinct()
        val (resting, free) = all.partition { (coolUntil["$t|$it"] ?: 0L) > now }
        if (free.isNotEmpty()) return free.take(4)
        return resting.sortedBy { coolUntil["$t|$it"] ?: 0L }.take(2)
    }

    private fun cool(apiKey: String, model: String, ms: Long) {
        coolUntil["${tag(apiKey)}|$model"] = System.currentTimeMillis() + ms
        persist()
    }

    /** Forget every "skip this" note (after the user saves a key or runs the test). */
    fun resetBlocks() {
        coolUntil.clear(); badKeyUntil.clear(); nextWarm = 0L
        persist()
    }

    /** Opens the connection in advance and learns which light models this key can use. */
    fun prewarm(apiKey: String) {
        val now = System.currentTimeMillis()
        val t = tag(apiKey)
        if (apiKey.isBlank() || (t == warmedTag && now < nextWarm)) return
        warmedTag = t
        nextWarm = now + 15 * 60 * 1000L   // until it succeeds
        Thread {
            try {
                val conn = (URL("$baseUrl/models?pageSize=200")
                    .openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000; readTimeout = 6000
                    setRequestProperty("x-goog-api-key", apiKey)
                }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (code in 200..299) {
                    nextWarm = System.currentTimeMillis() + 6 * 3600 * 1000L
                    val arr = JSONObject(text).optJSONArray("models") ?: JSONArray()
                    val names = ArrayList<String>()
                    val bad = listOf("tts", "image", "live", "audio", "native", "embedding", "robotics", "computer")
                    for (i in 0 until arr.length()) {
                        val m = arr.getJSONObject(i)
                        val name = m.optString("name").removePrefix("models/")
                        val methods = m.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                        if (!name.contains("flash-lite")) continue
                        if (!methods.contains("generateContent")) continue
                        if (bad.any { name.contains(it) }) continue
                        names.add(name)
                    }
                    val sorted = names.sortedWith(
                        compareByDescending<String> { it == "gemini-flash-lite-latest" }
                            .thenBy { it.contains("preview") || it.contains("exp") }
                            .thenByDescending { it })
                    if (sorted.isNotEmpty()) {
                        discovered = sorted.take(3)
                        persist()
                    }
                }
            } catch (_: Throwable) {}
        }.start()
    }

    /**
     * Text-only generation. Uses the main key; the spare key is used only when Google refuses the main key
     * itself (expired / blocked / invalid), not to get around the free quota.
     */
    fun generateFast(
        apiKey: String, preferred: String, contextText: String, extraRule: String, system: String,
        deadlineMs: Long = 10000, onWin: (String) -> Unit = {},
    ): String {
        val start = System.currentTimeMillis()
        val spare = spareKey().takeIf { it.isNotBlank() && it != apiKey }
        val mainBad = (badKeyUntil[tag(apiKey)] ?: 0L) > start
        val keys = when {
            spare == null -> listOf(apiKey)
            mainBad -> listOf(spare, apiKey)
            else -> listOf(apiKey, spare)
        }
        var last: GeminiException? = null
        for (k in keys) {
            val left = deadlineMs - (System.currentTimeMillis() - start)
            if (left < 500) break
            try {
                val out = raceModels(k, preferred, contextText, extraRule, system, left, deadlineMs, onWin)
                badKeyUntil.remove(tag(k))
                note(true, if (k == apiKey) "" else "（予備キー使用）", null)
                return out
            } catch (e: GeminiException) {
                last = e
                if (!e.keyProblem) break
                badKeyUntil[tag(k)] = System.currentTimeMillis() + 10 * 60 * 1000L
            }
        }
        val e = last ?: timeout(deadlineMs)
        note(false, "", e)
        throw e
    }

    private fun timeout(ms: Long) =
        GeminiException("${ms / 1000}秒以内に応答がありませんでした（Geminiが混雑中）", -3)

    /** Keeps the last success / failure for the settings screen. */
    private fun note(ok: Boolean, extra: String, e: GeminiException?) {
        val sp = store ?: return
        val at = java.text.SimpleDateFormat("M/d H:mm", java.util.Locale.JAPAN).format(java.util.Date())
        val ed = sp.edit()
        if (ok) ed.putString("lastOk", "$at $lastWinner$extra").putString("lastFail", "").putString("lastError", "")
        else ed.putString("lastFail", "$at ${e?.message}" + (if (e?.detail.isNullOrBlank()) "" else "\n詳細: ${e?.detail}"))
        ed.apply()
    }

    /**
     * Starts with the best model only. Another model is added at once when one fails, or when there is
     * no answer after 2.5s, so a normal rewrite costs a single request of the free quota.
     */
    private fun raceModels(
        apiKey: String, preferred: String, contextText: String, extraRule: String, system: String,
        budgetMs: Long, shownMs: Long, onWin: (String) -> Unit,
    ): String {
        val q = java.util.concurrent.LinkedBlockingQueue<Pair<String, Result<String>>>()
        val pending = ArrayDeque(candidates(apiKey, preferred))
        val retried = HashSet<String>()
        val start = System.currentTimeMillis()
        var running = 0
        var nextHedge = 0L
        var keyErrors = 0
        var quotaError: GeminiException? = null
        var last: GeminiException? = null

        fun launch(delayMs: Long) {
            val m = pending.removeFirstOrNull() ?: return
            running++
            val left = (budgetMs - (System.currentTimeMillis() - start)).coerceIn(1000L, 9000L).toInt()
            nextHedge = System.currentTimeMillis() + delayMs + (if (running == 1) 2500L else 1500L)
            Thread {
                val r = try {
                    if (delayMs > 0) Thread.sleep(delayMs)
                    Result.success(callAnyMode(apiKey, m, null, "", null, contextText, extraRule, system, left))
                } catch (e: Throwable) { Result.failure(e) }
                q.put(m to r)
            }.start()
        }

        launch(0)
        while (running > 0) {
            val now = System.currentTimeMillis()
            val left = budgetMs - (now - start)
            if (left <= 0) break
            val wait = if (pending.isEmpty()) left else minOf(left, nextHedge - now).coerceAtLeast(1L)
            val got = q.poll(wait, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (got == null) {
                if (pending.isNotEmpty() && System.currentTimeMillis() >= nextHedge) launch(0)
                continue
            }
            running--
            val (m, res) = got
            if (res.isSuccess) {
                if (lastWinner != m) { lastWinner = m; persist() }
                onWin(m)
                return res.getOrThrow()
            }
            val t = res.exceptionOrNull()
            val e = t as? GeminiException ?: GeminiException("エラー: ${t?.message ?: t?.javaClass?.simpleName}", -1)
            last = e
            if (e.keyProblem) {
                // Google sometimes refuses a good key once: believe it only the second time
                if (++keyErrors >= 2) throw e
                pending.addFirst(m)
                launch(400)
                continue
            }
            if (e.code == 429) quotaError = e
            if (e.coolMs > 0) cool(apiKey, m, e.coolMs)
            val transient = e.code == 500 || e.code == 503 || e.code == -4
            if (transient && retried.add(m)) pending.addLast(m)
            if (pending.isNotEmpty()) launch(if (e.code == -4 || pending.first() in retried) 500 else 0)
        }
        if (running > 0) throw timeout(shownMs)
        throw quotaError ?: last ?: timeout(shownMs)
    }

    /** Tries the given model, then fallbacks only when the model is not found (404). */
    fun generate(
        apiKey: String,
        model: String,
        audio: ByteArray?,
        audioMime: String,
        image: ByteArray?,
        contextText: String,
        extraRule: String,
        onTry: (String) -> Unit = {},
        system: String = SYSTEM_PROMPT,
    ): String {
        val models = (listOf(model) + Prefs.FALLBACK_MODELS).distinct()
        var last: GeminiException? = null
        for (m in models) {
            for (attempt in 0..1) {
                onTry(m)
                try {
                    return callAnyMode(apiKey, m, audio, audioMime, image, contextText, extraRule, system)
                } catch (e: GeminiException) {
                    last = e
                    // overloaded: retry same model once after a short wait
                    if ((e.code == 503 || e.code == 500) && attempt == 0) { Thread.sleep(1500); continue }
                    // model missing / overloaded / per-model quota: try next model
                    if (e.code == 404 || e.code == 503 || e.code == 500 || e.code == 429 || e.code == -3) break
                    throw e
                }
            }
        }
        throw last ?: GeminiException("不明なエラー", -1)
    }

    /** thinking settings to try, fastest first; the last one (no config) always works. */
    private val modeCache = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private const val MODES = 3

    private fun callAnyMode(
        apiKey: String, model: String, audio: ByteArray?, audioMime: String,
        image: ByteArray?, contextText: String, extraRule: String, system: String,
        readMs: Int = 30000,
    ): String {
        var mode = modeCache[model] ?: 0
        while (true) {
            try {
                val r = call(apiKey, model, audio, audioMime, image, contextText, extraRule, mode, system, readMs)
                if (modeCache[model] != mode) { modeCache[model] = mode; persist() }
                return r
            } catch (e: GeminiException) {
                if (e.code == 400 && !e.keyProblem && mode < MODES - 1) { mode++; continue }
                throw e
            }
        }
    }

    /** Text-only connectivity test. Returns "model: reply". */
    fun test(apiKey: String, model: String): String {
        var used = model
        // this key only: the spare key must not hide a problem with the main one
        val out = raceModels(apiKey, model, "【接続テスト】「OK」とだけ出力してください。", "", SYSTEM_PROMPT,
            10000L, 10000L) { used = it }
        note(true, "", null)
        return "$used（思考設定${modeCache[used] ?: "-"}／候補: ${candidates(apiKey, model).joinToString(" → ")}）→ $out"
    }

    private fun call(
        apiKey: String,
        model: String,
        audio: ByteArray?,
        audioMime: String,
        image: ByteArray?,
        contextText: String,
        extraRule: String,
        thinkingMode: Int,
        system: String,
        readMs: Int = 30000,
    ): String {
        val sys = if (extraRule.isBlank()) system
        else system + "\n\nユーザー固有の追加ルール:\n" + extraRule.trim()

        val userText = buildString {
            if (contextText.isNotBlank()) {
                append(contextText.trim())
                append("\n\n")
            }
            if (audio != null) append("添付音声の指示と内容に従って、送信する本文だけを出力してください。")
        }

        val parts = JSONArray().put(JSONObject().put("text", userText))
        if (image != null) {
            parts.put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", "image/jpeg")
                .put("data", Base64.encodeToString(image, Base64.NO_WRAP))))
        }
        if (audio != null) {
            parts.put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", audioMime)
                .put("data", Base64.encodeToString(audio, Base64.NO_WRAP))))
        }

        val body = JSONObject().apply {
            put("system_instruction", JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", sys))))
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", parts)
            }))
            val gc = JSONObject().put("temperature", 0.3)
            when (thinkingMode) {
                0 -> gc.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
                1 -> gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                else -> {}
            }
            put("generationConfig", gc)
        }

        val url = URL("$baseUrl/models/$model:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = minOf(15000, readMs / 2)
            readTimeout = readMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw errorOf(code, text, model, apiKey)
            }
            return parse(text)
        } catch (e: SocketTimeoutException) {
            throw GeminiException("Geminiの応答がタイムアウトしました（通信状況を確認してください）", -3)
        } catch (e: GeminiException) {
            throw e
        } catch (e: Exception) {
            throw GeminiException("通信エラー: ${e.javaClass.simpleName} ${e.message ?: ""}", -4)
        } finally {
            conn.disconnect()
        }
    }

    private fun errorOf(code: Int, text: String, model: String, apiKey: String): GeminiException {
        val err = try { JSONObject(text).optJSONObject("error") } catch (e: Exception) { null }
        val msg = (err?.optString("message") ?: text).take(300)
        var reason = ""
        var daily = false
        var retryMs = 0L
        val det = err?.optJSONArray("details")
        if (det != null) for (i in 0 until det.length()) {
            val d = det.optJSONObject(i) ?: continue
            if (d.has("reason")) reason = d.optString("reason")
            if (d.has("retryDelay"))
                retryMs = ((d.optString("retryDelay").removeSuffix("s").toDoubleOrNull() ?: 0.0) * 1000).toLong()
            val v = d.optJSONArray("violations")
            if (v != null) for (j in 0 until v.length())
                if ((v.optJSONObject(j)?.optString("quotaId") ?: "").contains("PerDay")) daily = true
        }
        val detail = "HTTP $code${if (reason.isBlank()) "" else " $reason"} [$model] $msg"
        val low = msg.lowercase()
        val keyProblem = code == 401 ||
            ((code == 400 || code == 403) && (low.contains("api key") || reason.startsWith("API_KEY"))) ||
            (code == 403 && (low.contains("project") || low.contains("unregistered") || reason == "SERVICE_DISABLED"))
        if (keyProblem) {
            val why = when {
                low.contains("leaked") -> "漏えい扱いで停止されています"
                low.contains("expired") -> "期限切れです"
                apiKey.startsWith("AIza") -> "旧形式（AIza…）のため拒否された可能性があります"
                else -> "Googleに拒否されました"
            }
            return GeminiException("APIキーが$why。設定①で新しいキーに替えてください", code, true, 0L, detail)
        }
        return when (code) {
            429 -> if (daily)
                GeminiException("本日分の無料枠を使い切りました（日本時間16〜17時頃に回復）", 429, false, msToReset(), detail)
            else
                GeminiException("短時間の無料枠上限です。1分ほど待ってください", 429, false, retryMs.coerceIn(20_000L, 120_000L), detail)
            403 -> GeminiException("モデル $model は使えません", 403, false, 3600_000L, detail)
            404 -> GeminiException("モデル $model が見つかりません", 404, false, 24 * 3600_000L, detail)
            500, 503 -> GeminiException("Geminiが混雑中です。少し待って再試行してください", code, false, 0L, detail)
            else -> GeminiException("Geminiエラー $code", code, false, 0L, detail)
        }
    }

    /** Daily quota returns at midnight Pacific time. */
    private fun msToReset(): Long {
        val z = java.time.ZonedDateTime.now(java.time.ZoneId.of("America/Los_Angeles"))
        return java.time.Duration.between(z, z.toLocalDate().plusDays(1).atStartOfDay(z.zone)).toMillis() + 60_000L
    }

    private fun parse(json: String): String {
        val root = JSONObject(json)
        val cands = root.optJSONArray("candidates")
        if (cands == null || cands.length() == 0) {
            val reason = root.optJSONObject("promptFeedback")?.optString("blockReason") ?: ""
            throw GeminiException("結果が空でした $reason", -2)
        }
        val parts = cands.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
            ?: throw GeminiException("結果が空でした（${cands.getJSONObject(0).optString("finishReason")}）", -2)
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (p.optBoolean("thought", false)) continue
            sb.append(p.optString("text", ""))
        }
        val out = sb.toString().trim().trim('「', '」').trim()
        if (out.isEmpty()) throw GeminiException("結果が空でした", -2)
        return out
    }
}
