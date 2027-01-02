package com.studynote.app.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Base64OutputStream
import com.studynote.app.settings.AppSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * API 키 방식에서 AI 하나에 묻는 공통 모양. 기능 코드(수업 정리·문제 더 만들기·교재 질문)는 이것만 부르고,
 * 어느 회사인지는 AiClients.of(settings, p) 의 p(claude | chatgpt | gemini)로만 안다.
 */
interface AiClient {
    val model: String

    /** [schema] 에 맞는 JSON 문자열 하나를 돌려준다 */
    fun structured(system: String, inputs: List<LectureInput>, schema: Map<String, Any>, maxTokens: Long): String

    /**
     * 대화. [context] 는 첫 질문 앞에 붙는 자료(글·그림), [turns] 는 (사용자인가, 글) 차례대로 — 첫째는 사용자의 질문.
     * 답은 받는 대로 [onText] 에 조각으로 흘려 주고(한 번에 올 수도 있음), 끝나면 전체 답을 돌려준다.
     */
    fun chat(system: String, context: List<LectureInput>, turns: List<Pair<Boolean, String>>, onText: (String) -> Unit): String
}

/** API 가 돌려준 오류. [message] 는 사람이 읽을 말 */
class AiHttpException(val status: Int, msg: String) : IOException(msg) {
    /** 잠시 뒤 다시 하면 될 수도 있는 오류 */
    val temporary get() = status == 429 || status >= 500
}

object AiClients {
    fun of(settings: AppSettings, p: String): AiClient {
        val ai = AiProviders.api(p) ?: throw IllegalArgumentException("알 수 없는 AI 입니다: $p")
        val key = settings.apiKeyOf(p)
        if (key.isBlank()) throw IllegalStateException("설정에서 ${ai.name} API 키를 넣어 주세요")
        val model = settings.modelOf(p)
        return when (p) {
            "chatgpt" -> OpenAiClient(key, model)
            "gemini" -> GeminiClient(key, model)
            else -> ClaudeService(key, model)
        }
    }
}

// ---------- 기능: 어느 AI 든 같은 기준으로 ----------

/** 수업 전체 정리. 반환값은 Schemas.lecture() 를 따르는 JSON 문자열 */
fun AiClient.summarizeLecture(inputs: List<LectureInput>): String =
    parsedJson { structured(LecturePrompt.SYSTEM, inputs + LectureInput.Text(LecturePrompt.LECTURE), Schemas.lecture(), 32000L) }

/** 기존 정리를 바탕으로 새 문제 추가 출제 */
fun AiClient.moreQuiz(summaryJson: String, existingQuestions: List<String>, count: Int, difficulty: String): String {
    val prompt = buildString {
        appendLine("다음은 한 수업의 AI 정리 결과(JSON)입니다.")
        appendLine("<lecture_summary>"); appendLine(summaryJson); appendLine("</lecture_summary>")
        appendLine("이미 출제된 문제들 (중복 금지):")
        existingQuestions.forEach { appendLine("- $it") }
        appendLine()
        appendLine("이 수업 내용으로 난이도 '$difficulty' 문제를 ${count}개 새로 출제하세요. 객관식과 단답형을 섞고, 단순 암기보다 이해·적용을 묻는 문제를 포함하세요.")
    }
    return parsedJson { structured(LecturePrompt.SYSTEM, listOf(LectureInput.Text(prompt)), Schemas.quizOnly(), 16000L) }
}

/** 일부 모델이 ```json 울타리를 붙이므로 벗기고, JSON 이 아니면 한 번 더 시도한다 */
private fun parsedJson(call: () -> String): String {
    repeat(2) {
        val t = stripFence(call())
        if (runCatching { JSONObject(t) }.isSuccess) return t
    }
    throw IllegalStateException("AI 응답을 해석하지 못했습니다. 다시 시도해 주세요.")
}

internal fun stripFence(t: String) = t.trim().removePrefix("```json").removePrefix("```JSON").removePrefix("```").removeSuffix("```").trim()

object LecturePrompt {
    val SYSTEM = """
        당신은 학생의 수업 노트를 정리해 주는 학습 도우미입니다.
        입력으로 (1) 학생이 태블릿에 손으로 쓴 필기 페이지 이미지(키보드로 입력한 텍스트 위에 펜으로 첨삭한 페이지도 있음), (2) 칠판 사진, (3) 학생이 교재(ebook) 위에 펜으로 밑줄·형광펜·메모를 한 부분(원문 텍스트와 표기 모습 이미지), (4) 수업 녹음의 음성 전사본(타임스탬프 포함)이 주어집니다.
        교재 표기는 학생이 중요하다고 여긴 부분이니, 녹음·필기에서 같은 내용을 다룬 곳과 연결하고 정리에서 강조하세요.
        각 필기 페이지와 사진에는 그것이 작성/촬영된 녹음 시간대가 표시되어 있으니, 같은 시간대의 설명과 필기를 서로 연결해서 이해하세요.
        음성 전사본에는 인식 오류가 있을 수 있으니 필기·칠판 내용과 문맥으로 바로잡으세요.
        필기를 읽을 수 없거나 내용이 불확실하면 지어내지 말고 '(판독 불가)' 또는 '확인 필요'라고 표시하세요.
        모든 결과는 한국어로, 학생이 시험 공부에 바로 쓸 수 있게 명확하고 구조적으로 작성하세요.
        수식은 LaTeX 대신 읽기 쉬운 일반 텍스트 표기(예: x^2, √2, ∫)를 쓰세요.
    """.trimIndent()

    val LECTURE = """
        위 자료로 이 수업을 정리해 주세요.
        - title: 수업 주제를 한 줄로
        - summary: 수업 흐름에 따른 요약 (마크다운 소제목/글머리표 사용, 핵심 설명·예시 포함)
        - keyPoints: 시험에 나올 만한 핵심 개념 5~10개 (point: 한 문장, detail: 부연 설명)
        - terms: 중요 용어와 정의
        - pageNotes: 각 필기 페이지를 텍스트로 깔끔하게 옮기고 빠진 설명을 녹음 내용으로 보충
        - boardNotes: 각 칠판 사진의 내용을 텍스트로 옮김
        - bookNotes: 교재에 표기한 부분마다 (book: 교재 제목, quote: 표기한 원문 구절(밑줄·형광펜이 닿은 부분을 짧게 그대로), note: 그 부분이 무슨 뜻이고 수업에서 어떻게 다뤄졌는지, 펜 메모가 있으면 그 내용 포함. 외국어 원서면 한국어 해석 포함). 교재 표기가 없으면 빈 배열
        - flashcards: 복습용 암기 카드 8~15장 (앞면 질문, 뒷면 답)
        - quiz: 객관식(보기 4개, answerIndex 는 0부터)과 단답형을 섞어 6~10문제, 각 문제 해설 포함. 단답형은 choices 를 빈 배열, answerIndex 를 -1 로
        - reviewTips: 복습 순서와 방법 제안 (오늘/3일 후/1주 후)
        - unclearParts: 필기나 녹음에서 불확실해서 선생님께 확인하면 좋을 부분
    """.trimIndent()
}

// ---------- HTTP 공통 ----------

/** JSON 본문을 흘려 쓴다: 이미지는 base64 로 바로 써서 큰 문자열을 만들지 않는다 */
internal class JsonOut(private val out: OutputStream) {
    fun raw(s: String) = out.write(s.toByteArray(Charsets.UTF_8))
    fun str(s: String) = raw(JSONObject.quote(s))
    /** "..." 안에 이미지의 base64 (prefix 가 있으면 앞에, 예: data URL) */
    fun image(bmp: Bitmap, png: Boolean, prefix: String = "") {
        raw("\"$prefix")
        out.flush()
        val b64 = Base64OutputStream(NonClosing(out), Base64.NO_WRAP)
        bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, b64)
        b64.close()
        raw("\"")
    }

    private class NonClosing(private val o: OutputStream) : OutputStream() {
        override fun write(b: Int) = o.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = o.write(b, off, len)
        override fun flush() = o.flush()
        override fun close() = o.flush()
    }
}

internal fun mimeOf(png: Boolean) = if (png) "image/png" else "image/jpeg"

internal fun postJson(url: String, headers: Map<String, String>, provider: String, body: (JsonOut) -> Unit): HttpURLConnection {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.requestMethod = "POST"
    conn.connectTimeout = 30_000
    conn.readTimeout = 10 * 60 * 1000
    conn.doOutput = true
    conn.setChunkedStreamingMode(64 * 1024)
    conn.setRequestProperty("content-type", "application/json; charset=utf-8")
    headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
    BufferedOutputStream(conn.outputStream, 64 * 1024).use { body(JsonOut(it)) }
    val code = conn.responseCode
    if (code !in 200..299) {
        val text = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        throw apiError(provider, code, text)
    }
    return conn
}

/** 회사마다 다른 오류를 사람 말로 */
internal fun apiError(provider: String, code: Int, body: String): AiHttpException {
    val name = AiProviders.api(provider)?.name ?: "AI"
    val detail = runCatching {
        val t = body.trim()
        val e = if (t.startsWith("[")) JSONArray(t).getJSONObject(0).optJSONObject("error") else JSONObject(t).optJSONObject("error")
        e?.optString("message").orEmpty()
    }.getOrDefault("")
    val msg = when (code) {
        401, 403 -> "$name API 키가 올바르지 않거나 쓸 수 없습니다. 설정에서 확인하세요 ($code)"
        429 -> "$name: 요청이 너무 많거나 사용 한도를 넘었습니다. 잠시 뒤 다시 해 보세요"
        413 -> "$name: 보낼 자료가 너무 큽니다 (이미지가 많음). 다른 AI 를 쓰거나 페이지를 줄여 보세요"
        else -> "$name API 오류 ($code)" + if (detail.isNotBlank()) ": $detail" else ""
    }
    return AiHttpException(code, msg)
}

/** SSE: data: 줄마다 JSON 을 넘긴다 */
internal fun readSse(conn: HttpURLConnection, onEvent: (JSONObject) -> Unit) {
    conn.inputStream.bufferedReader().use { r ->
        while (true) {
            val line = r.readLine() ?: break
            if (!line.startsWith("data: ")) continue
            val data = line.substring(6)
            if (data == "[DONE]") continue
            val ev = runCatching { JSONObject(data) }.getOrNull() ?: continue
            onEvent(ev)
        }
    }
}

private fun refused(name: String) = AiRefusedException("$name 가 이 요청에는 답하지 않았습니다. 내용을 바꿔 보세요.")
private fun truncated() = IllegalStateException("AI 응답이 너무 길어 잘렸습니다. 양을 줄여 다시 시도하세요.")

// ---------- GPT (OpenAI Responses API) ----------
class OpenAiClient(private val key: String, override val model: String) : AiClient {
    private val url = "https://api.openai.com/v1/responses"
    private val headers get() = mapOf("authorization" to "Bearer $key")

    private fun JsonOut.userContent(inputs: List<LectureInput>) {
        raw("[")
        inputs.forEachIndexed { i, input ->
            if (i > 0) raw(",")
            when (input) {
                is LectureInput.Text -> { raw("{\"type\":\"input_text\",\"text\":"); str(input.text); raw("}") }
                is LectureInput.Image -> { raw("{\"type\":\"input_image\",\"image_url\":"); image(input.bitmap, input.png, "data:${mimeOf(input.png)};base64,"); raw("}") }
            }
        }
        raw("]")
    }

    private var status = "completed"
    private var reason = ""
    private fun textOf(r: JSONObject): String {
        status = r.optString("status", status)
        reason = r.optJSONObject("incomplete_details")?.optString("reason").orEmpty()
        if (r.has("output_text") && r.opt("output_text") is String) return r.getString("output_text")
        val sb = StringBuilder()
        val out = r.optJSONArray("output") ?: return ""
        for (i in 0 until out.length()) {
            val o = out.getJSONObject(i)
            if (o.optString("type") != "message") continue
            val c = o.optJSONArray("content") ?: continue
            for (j in 0 until c.length()) c.getJSONObject(j).takeIf { it.optString("type") == "output_text" }?.let { sb.append(it.optString("text")) }
        }
        return sb.toString()
    }

    override fun structured(system: String, inputs: List<LectureInput>, schema: Map<String, Any>, maxTokens: Long): String {
        val conn = postJson(url, headers, "chatgpt") { w ->
            w.raw("{\"model\":"); w.str(model)
            w.raw(",\"instructions\":"); w.str(system)
            w.raw(",\"max_output_tokens\":$maxTokens,\"input\":[{\"role\":\"user\",\"content\":")
            w.userContent(inputs)
            w.raw("}],\"text\":{\"format\":{\"type\":\"json_schema\",\"name\":\"answer\",\"strict\":true,\"schema\":")
            w.raw(JSONObject(schema).toString())
            w.raw("}}}")
        }
        val r = try { JSONObject(conn.inputStream.bufferedReader().use { it.readText() }) } finally { conn.disconnect() }
        val out = textOf(r)
        if (status == "incomplete") throw if (reason == "content_filter") refused("GPT") else truncated()
        return out
    }

    override fun chat(system: String, context: List<LectureInput>, turns: List<Pair<Boolean, String>>, onText: (String) -> Unit): String {
        require(turns.isNotEmpty() && turns.first().first)
        val conn = postJson(url, headers, "chatgpt") { w ->
            w.raw("{\"model\":"); w.str(model)
            w.raw(",\"instructions\":"); w.str(system)
            w.raw(",\"max_output_tokens\":8000,\"stream\":true,\"input\":[")
            turns.forEachIndexed { i, (user, text) ->
                if (i > 0) w.raw(",")
                if (i == 0) { w.raw("{\"role\":\"user\",\"content\":"); w.userContent(context + LectureInput.Text(text)); w.raw("}") }
                else { w.raw("{\"role\":\"${if (user) "user" else "assistant"}\",\"content\":"); w.str(text); w.raw("}") }
            }
            w.raw("]}")
        }
        val all = StringBuilder()
        try {
            readSse(conn) { ev ->
                when (ev.optString("type")) {
                    "response.output_text.delta" -> ev.optString("delta").takeIf { it.isNotEmpty() }?.let { all.append(it); onText(it) }
                    "response.completed", "response.incomplete" -> {
                        val t = textOf(ev.optJSONObject("response") ?: JSONObject())
                        if (t.length > all.length && t.startsWith(all)) { onText(t.substring(all.length)); all.setLength(0); all.append(t) }
                    }
                    "response.failed", "error" -> throw AiHttpException(500,
                        ev.optJSONObject("response")?.optJSONObject("error")?.optString("message")
                            ?: ev.optString("message").ifBlank { "GPT API 오류" })
                }
            }
        } finally { conn.disconnect() }
        if (status == "incomplete" && all.isBlank()) throw if (reason == "content_filter") refused("GPT") else truncated()
        return all.toString()
    }
}

// ---------- Gemini (generateContent) ----------
class GeminiClient(private val key: String, override val model: String) : AiClient {
    private val url get() = "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(model, "UTF-8")}:generateContent?key=${URLEncoder.encode(key, "UTF-8")}"

    private fun JsonOut.parts(inputs: List<LectureInput>) {
        raw("[")
        inputs.forEachIndexed { i, input ->
            if (i > 0) raw(",")
            when (input) {
                is LectureInput.Text -> { raw("{\"text\":"); str(input.text); raw("}") }
                is LectureInput.Image -> { raw("{\"inlineData\":{\"mimeType\":\"${mimeOf(input.png)}\",\"data\":"); image(input.bitmap, input.png); raw("}}") }
            }
        }
        raw("]")
    }

    /** (turns: (user 인가, parts)) → 답 글 */
    private fun send(system: String, contents: List<Pair<Boolean, List<LectureInput>>>, schema: Map<String, Any>?, withSchema: Boolean, maxTokens: Long): String {
        val conn = postJson(url, emptyMap(), "gemini") { w ->
            w.raw("{\"systemInstruction\":{\"parts\":[{\"text\":"); w.str(system); w.raw("}]},\"contents\":[")
            contents.forEachIndexed { i, (user, parts) ->
                if (i > 0) w.raw(",")
                w.raw("{\"role\":\"${if (user) "user" else "model"}\",\"parts\":")
                // 스키마를 받지 않는 모델이면 스키마를 글로 알려 준다 (마지막 사용자 글 뒤에)
                val ps = if (schema != null && !withSchema && i == contents.lastIndex)
                    parts + LectureInput.Text("아래 JSON 스키마에 맞는 JSON 하나로만 답하세요 (설명 없이):\n${JSONObject(schema)}") else parts
                w.parts(ps)
                w.raw("}")
            }
            w.raw("],\"generationConfig\":{\"maxOutputTokens\":$maxTokens")
            if (schema != null) {
                w.raw(",\"responseMimeType\":\"application/json\"")
                if (withSchema) { w.raw(",\"responseJsonSchema\":"); w.raw(JSONObject(schema).toString()) }
            }
            w.raw("}}")
        }
        val r = try { JSONObject(conn.inputStream.bufferedReader().use { it.readText() }) } finally { conn.disconnect() }
        val c = r.optJSONArray("candidates")?.optJSONObject(0)
        val sb = StringBuilder()
        c?.optJSONObject("content")?.optJSONArray("parts")?.let { ps ->
            for (i in 0 until ps.length()) ps.getJSONObject(i).takeIf { it.has("text") && !it.optBoolean("thought") }?.let { sb.append(it.optString("text")) }
        }
        val fin = c?.optString("finishReason").orEmpty().ifBlank { r.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty() }
        if (sb.isBlank() && Regex("SAFETY|PROHIBITED|BLOCK|RECITATION|SPII", RegexOption.IGNORE_CASE).containsMatchIn(fin)) throw refused("Gemini")
        if (fin == "MAX_TOKENS" && (schema != null || sb.isBlank())) throw truncated()
        return sb.toString()
    }

    override fun structured(system: String, inputs: List<LectureInput>, schema: Map<String, Any>, maxTokens: Long): String {
        val contents = listOf(true to inputs)
        return try {
            send(system, contents, schema, withSchema = true, maxTokens = maxTokens)
        } catch (e: AiHttpException) {
            if (e.status != 400) throw e
            send(system, contents, schema, withSchema = false, maxTokens = maxTokens)   // 스키마 필드를 거절하는 모델
        }
    }

    override fun chat(system: String, context: List<LectureInput>, turns: List<Pair<Boolean, String>>, onText: (String) -> Unit): String {
        require(turns.isNotEmpty() && turns.first().first)
        val contents = turns.mapIndexed { i, (user, text) ->
            user to (if (i == 0) context + LectureInput.Text(text) else listOf(LectureInput.Text(text)))
        }
        // 스트리밍 없이 끝에 한 번
        return send(system, contents, null, withSchema = false, maxTokens = 8000L).also { onText(it) }
    }
}
