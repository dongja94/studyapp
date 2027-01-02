package com.studynote.app.ai

import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.util.Base64OutputStream
import com.studynote.app.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class ServerException(val status: Int, msg: String) : IOException(msg)

/**
 * 스터디노트 서버 (studynote.begentgroup.com) 와 주고받기.
 *  - 노트(필기·사진·교재 표기 이미지 + 글) 올리기 → AI 커넥터(Claude·ChatGPT·Gemini)가 서버에서 읽고 정리를 저장
 *  - 정리 상태·결과 가져오기, "문제 더 만들기" 요청
 */
class StudyServer(private val settings: AppSettings) {
    private val base get() = settings.serverUrl

    /** 서버의 노트 번호: 설치 번호-s수업번호 */
    fun clientId(sessionId: Long) = "${settings.installId}-s$sessionId"
    fun sessionIdOf(clientId: String): Long? =
        clientId.removePrefix("${settings.installId}-s").takeIf { it != clientId }?.toLongOrNull()

    /** Begent 계정(SSO): 앱이 받은 code 를 서버가 교환하고 앱 세션 토큰을 준다 */
    suspend fun ssoExchange(code: String, verifier: String, redirectUri: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject().put("code", code).put("code_verifier", verifier).put("redirect_uri", redirectUri)
            .put("client", "android").put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
        val res = call("POST", "/api/auth/sso/exchange", body.toString(), auth = false)
        val token = res.getString("token")
        settings.serverToken = token
        settings.serverUser = res.getJSONObject("user").let { u -> u.optString("name").ifBlank { u.optString("username") } }
        settings.serverUsername = res.getJSONObject("user").optString("username")
        token
    }

    /** AI 커넥터 로그인 계정: 내 ID, 내가 정한 관리 계정들(여러 개), 나를 관리 계정으로 정한 사람들 */
    data class Delegation(val username: String, val managers: List<String>, val members: List<String>)

    private fun delegationOf(o: JSONObject): Delegation {
        val ms = o.optJSONArray("managers")
        val managers = if (ms != null) List(ms.length()) { ms.getJSONObject(it).optString("username") }.filter { it.isNotBlank() }
            else listOfNotNull(o.optJSONObject("manager")?.optString("username")?.takeIf { it.isNotBlank() })   // 예전 서버
        val arr = o.optJSONArray("members")
        val d = Delegation(
            username = o.optJSONObject("user")?.optString("username").orEmpty(),
            managers = managers,
            members = List(arr?.length() ?: 0) { arr!!.getJSONObject(it).optString("username") },
        )
        if (d.username.isNotBlank()) settings.serverUsername = d.username
        settings.connectorManager = d.managers.joinToString(", ")
        return d
    }

    suspend fun delegation(): Delegation = withContext(Dispatchers.IO) { delegationOf(call("GET", "/api/me/delegation", null)) }

    /** 관리 계정들 정하기 (통째로 바꿈, 빈 목록이면 비움 = 내 계정으로 연결) */
    suspend fun setManagers(usernames: List<String>): Delegation = withContext(Dispatchers.IO) {
        delegationOf(call("PUT", "/api/me/managers", JSONObject().put("usernames", org.json.JSONArray(usernames)).toString()))
    }

    /** 앱 푸시(FCM) 기기 토큰 */
    suspend fun registerPush(token: String) = withContext(Dispatchers.IO) {
        call("POST", "/api/push/register", JSONObject().put("token", token).put("platform", "android").toString())
    }

    suspend fun unregisterPush(token: String) = withContext(Dispatchers.IO) {
        call("POST", "/api/push/unregister", JSONObject().put("token", token).toString())
    }

    /**
     * 커넥터가 연결된 AI (claude | chatgpt | gemini; 커넥터 로그인 계정의 연결 포함)를 받아 설정에 반영한다.
     * 처음 보는 연결은 '쓰는 AI' 에 자동으로 켠다. 새로 켠 것을 돌려준다.
     */
    suspend fun syncConnectedAis(): List<String> = withContext(Dispatchers.IO) {
        val arr = call("GET", "/api/ai/grants", null).optJSONArray("connected")
        settings.syncConnectedAis(List(arr?.length() ?: 0) { arr!!.optString(it) })
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        runCatching { call("POST", "/api/logout", "{}") }
        settings.serverToken = ""
        settings.serverUser = ""
        settings.serverUsername = ""
        settings.connectorManager = ""
    }

    /** 노트 올리기. 이미지는 base64 로 바로 흘려 보내 메모리를 아낀다. 반환: 서버의 note JSON */
    suspend fun uploadNote(
        sessionId: Long, subject: String, title: String, date: String, inputs: List<LectureInput>,
    ): JSONObject = withContext(Dispatchers.IO) {
        val conn = open("PUT", "/api/notes/${clientId(sessionId)}", auth = true)
        conn.setRequestProperty("content-type", "application/json; charset=utf-8")
        conn.doOutput = true
        conn.setChunkedStreamingMode(64 * 1024)
        conn.readTimeout = 10 * 60 * 1000
        BufferedOutputStream(conn.outputStream, 64 * 1024).use { out ->
            fun w(s: String) = out.write(s.toByteArray(Charsets.UTF_8))
            w("{\"subject\":${JSONObject.quote(subject)},\"title\":${JSONObject.quote(title)},\"date\":${JSONObject.quote(date)},\"parts\":[")
            inputs.forEachIndexed { i, input ->
                if (i > 0) w(",")
                when (input) {
                    is LectureInput.Text -> w("{\"t\":\"text\",\"text\":${JSONObject.quote(input.text)}}")
                    is LectureInput.Image -> {
                        w("{\"t\":\"image\",\"mime\":\"${if (input.png) "image/png" else "image/jpeg"}\",\"data\":\"")
                        out.flush()
                        val b64 = Base64OutputStream(NonClosing(out), Base64.NO_WRAP)
                        input.bitmap.compress(if (input.png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, b64)
                        b64.close()
                        w("\"}")
                    }
                }
            }
            w("]}")
        }
        read(conn).getJSONObject("note")
    }

    /** 내 노트 목록 (정리 상태·판 번호) */
    suspend fun notes(): List<JSONObject> = withContext(Dispatchers.IO) {
        val arr = call("GET", "/api/notes", null).getJSONArray("notes")
        List(arr.length()) { arr.getJSONObject(it) }
    }

    /** 노트 하나 (summary 포함) */
    suspend fun note(clientId: String): JSONObject = withContext(Dispatchers.IO) {
        call("GET", "/api/notes/${URLEncoder.encode(clientId, "UTF-8")}", null).getJSONObject("note")
    }

    suspend fun requestMoreQuiz(sessionId: Long, count: Int, difficulty: String) = withContext(Dispatchers.IO) {
        call("POST", "/api/notes/${clientId(sessionId)}/request",
            JSONObject().put("kind", "more_quiz").put("count", count).put("difficulty", difficulty).toString())
    }

    suspend fun deleteNote(sessionId: Long) = withContext(Dispatchers.IO) {
        try { call("DELETE", "/api/notes/${clientId(sessionId)}", null) } catch (e: ServerException) { if (e.status != 404) throw e }
    }

    // ---------- HTTP ----------
    private fun open(method: String, path: String, auth: Boolean): HttpURLConnection {
        val conn = URL(base + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("accept", "application/json")
        if (auth) {
            val t = settings.serverToken
            if (t.isBlank()) throw ServerException(401, "스터디노트 서버에 로그인하세요 (설정)")
            conn.setRequestProperty("authorization", "Bearer $t")
        }
        return conn
    }

    private fun call(method: String, path: String, body: String?, auth: Boolean = true): JSONObject {
        val conn = open(method, path, auth)
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        return read(conn, auth)
    }

    private fun read(conn: HttpURLConnection, authed: Boolean = true): JSONObject {
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val obj = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (code !in 200..299) {
                if (code == 401 && authed) settings.serverToken = ""   // 로그인이 풀림 → 다시 로그인하게
                throw ServerException(code, obj.optString("error").ifBlank { "서버 오류 ($code)" })
            }
            return obj
        } finally {
            conn.disconnect()
        }
    }

    /** Base64OutputStream 을 닫아도 바깥 스트림은 열어 둔다 */
    private class NonClosing(private val out: OutputStream) : OutputStream() {
        override fun write(b: Int) = out.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun flush() = out.flush()
        override fun close() = out.flush()
    }
}
