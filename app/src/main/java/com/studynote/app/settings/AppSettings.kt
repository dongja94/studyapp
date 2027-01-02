package com.studynote.app.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.studynote.app.ai.AiProviders
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 앱 설정. AI API 키(Claude·GPT·Gemini)는 Android Keystore(AES-GCM)로 암호화해서 이 기기에만 저장한다 (서버로 보내지 않음).
 */
class AppSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // ---------- API 키 방식 (회사마다 키·모델) ----------
    /** Claude 키는 예전 버전과 같은 자리(apiKeyEnc)에 둔다 */
    private fun keyPref(p: String) = if (p == "claude") KEY_API else "$KEY_API.$p"
    private fun modelPref(p: String) = if (p == "claude") "model" else "model.$p"

    fun apiKeyOf(p: String): String = prefs.getString(keyPref(p), null)?.let { decrypt(it) } ?: ""
    fun setApiKey(p: String, value: String) {
        prefs.edit().putString(keyPref(p), if (value.isBlank()) null else encrypt(value.trim())).apply()
    }

    fun modelOf(p: String): String {
        val models = AiProviders.api(p)?.models ?: return ""
        val m = prefs.getString(modelPref(p), null)
        if (models.any { it.id == m }) return m!!
        // 예전 버전의 Claude 모델 (기본 claude-opus-5-5 였음) → 같은 계열의 지금 모델
        if (p == "claude" && m != null) models.firstOrNull { it.id.startsWith(m.substringBeforeLast('-').substringBeforeLast('-')) }?.let { return it.id }
        return models.first().id
    }
    fun setModel(p: String, model: String) = prefs.edit().putString(modelPref(p), model).apply()

    /** 키를 넣은 API 들 */
    val apiList: List<String> get() = AiProviders.API.map { it.key }.filter { apiKeyOf(it).isNotBlank() }

    /** 마지막으로 고른 API */
    var lastApi: String
        get() = prefs.getString("apiAi", null)?.takeIf { it in apiList } ?: apiList.firstOrNull() ?: "claude"
        set(value) = prefs.edit().putString("apiAi", value).apply()

    fun apiLabel(p: String) = "${AiProviders.api(p)?.name ?: p} (${modelOf(p).removePrefix("claude-")})"

    // ---------- 커넥터 방식 (쓰는 AI 앱) ----------
    /** 마지막으로 고른 커넥터 AI */
    var provider: String
        get() = prefs.getString("ai", null)?.takeIf { AiProviders.connector(it) != null } ?: "claude"
        set(value) {
            prefs.edit().putString("ai", value).apply()
            if (value !in enabledAis) enabledAis = enabledAis + value
        }

    /** 쓰는 커넥터 AI 들 (비면 마지막으로 고른 것 하나) */
    var enabledAis: List<String>
        get() {
            val v = prefs.getString("ais", null)?.split(',')?.filter { AiProviders.connector(it) != null }.orEmpty()
            return v.ifEmpty { listOf(prefs.getString("ai", null)?.takeIf { AiProviders.connector(it) != null } ?: "claude") }
        }
        set(list) {
            val v = AiProviders.CONNECTOR.map { it.key }.filter { it in list }
            prefs.edit().putString("ais", v.joinToString(",")).apply()
            if (v.isNotEmpty() && prefs.getString("ai", null) !in v) prefs.edit().putString("ai", v.first()).apply()
        }

    /** 서버에 커넥터가 연결된 AI (설정 화면에 '연결됨' 으로 보인다) */
    var connectedAis: List<String>
        get() = prefs.getString("aisConnected", "")!!.split(',').filter { it.isNotBlank() }
        set(value) = prefs.edit().putString("aisConnected", value.joinToString(",")).apply()

    /**
     * 서버에 연결된 AI 를 처음 보면 쓰는 AI 에 자동으로 더한다 (한 번만: 사용자가 끄면 다시 켜지 않는다).
     * 새로 켠 것을 돌려준다.
     */
    fun syncConnectedAis(keys: List<String>): List<String> {
        connectedAis = keys
        val seen = prefs.getString("aisSeen", "")!!.split(',').filter { it.isNotBlank() }
        val fresh = keys.filter { AiProviders.connector(it) != null && it !in seen }
        if (fresh.isEmpty()) return emptyList()
        val before = enabledAis
        val had = prefs.getString("ais", null) != null
        val base = if (had || provider in keys) before else emptyList()
        enabledAis = base + fresh
        prefs.edit().putString("aisSeen", (seen + fresh).joinToString(",")).apply()
        return fresh.filter { it !in before }
    }

    /** Gemini 처럼 질문을 채워 열 수 없는 AI 의 '붙여넣기 안내' 를 다시 보지 않기 */
    fun pasteHintSkipped(k: String) = prefs.getBoolean("pasteHint.$k", false)
    fun skipPasteHint(k: String) = prefs.edit().putBoolean("pasteHint.$k", true).apply()

    // ---------- 수업 정리 ----------
    /**
     * 수업이 끝나면 자동으로 정리할 AI: "api:<p>"(키로 바로) 또는 "ai:<k>"(서버에 올리고 그 AI 가 커넥터로 정리).
     * 예전 버전의 aiMode(API | CONNECTOR) 를 이어받는다.
     */
    var summaryVia: String
        get() = prefs.getString("summaryVia", null)
            ?: if (prefs.getString("aiMode", MODE_API) == MODE_CONNECTOR) "ai:claude" else "api:claude"
        set(value) = prefs.edit().putString("summaryVia", value).apply()

    /** 이 수업의 정리를 마지막으로 어느 AI 로 요청했는지 (화면 안내용) */
    fun sessionVia(sessionId: Long): String = prefs.getString("via_$sessionId", null) ?: summaryVia
    fun setSessionVia(sessionId: Long, via: String) = prefs.edit().putString("via_$sessionId", via).apply()

    /** 자동 정리가 커넥터 방식인가 */
    val connectorMode get() = summaryVia.startsWith("ai:")

    var serverUrl: String
        get() = prefs.getString("serverUrl", DEFAULT_SERVER) ?: DEFAULT_SERVER
        set(value) = prefs.edit().putString("serverUrl", value.trim().trimEnd('/').ifBlank { DEFAULT_SERVER }).apply()

    /** 스터디노트 서버 로그인 토큰 (Keystore 암호화) */
    var serverToken: String
        get() = prefs.getString(KEY_SERVER_TOKEN, null)?.let { decrypt(it) } ?: ""
        set(value) {
            prefs.edit().putString(KEY_SERVER_TOKEN, if (value.isBlank()) null else encrypt(value)).apply()
        }

    var serverUser: String
        get() = prefs.getString("serverUser", "") ?: ""
        set(value) = prefs.edit().putString("serverUser", value).apply()

    /** 스터디노트 서버의 내 ID (AI 에 알려 주는 ID) */
    var serverUsername: String
        get() = prefs.getString("serverUsername", "") ?: ""
        set(value) = prefs.edit().putString("serverUsername", value).apply()

    /** AI 커넥터 로그인 계정(관리 계정) ID 들을 쉼표로 ("academy, mom"). 비면 내 계정으로 연결. 서버 값을 따라 저장해 둔다 */
    var connectorManager: String
        get() = prefs.getString("connectorManager", "") ?: ""
        set(value) = prefs.edit().putString("connectorManager", value).apply()

    val connectorManagers: List<String> get() = connectorManager.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** 서버에 등록한 푸시 토큰 (로그인·토큰이 바뀌면 다시 등록) */
    var pushRegistered: String
        get() = prefs.getString("pushRegistered", "") ?: ""
        set(value) = prefs.edit().putString("pushRegistered", value).apply()

    val serverLoggedIn get() = serverToken.isNotBlank()

    /** 이 기기 설치를 구별하는 번호 (서버의 노트 번호 = 설치 번호-수업 번호) */
    val installId: String
        get() = prefs.getString("installId", null) ?: java.util.UUID.randomUUID().toString().replace("-", "").take(12)
            .also { prefs.edit().putString("installId", it).apply() }

    /** 서버에서 가져온 정리의 판 번호 (새 판이 있을 때만 다시 받는다) */
    fun syncedVersion(sessionId: Long): Int = prefs.getInt("srvver_$sessionId", 0)
    fun setSyncedVersion(sessionId: Long, v: Int) = prefs.edit().putInt("srvver_$sessionId", v).apply()

    /** 시간표상 수업 시간에는 AI 처리를 미룬다 */
    var blockAiDuringClass: Boolean
        get() = prefs.getBoolean("blockAiDuringClass", true)
        set(value) = prefs.edit().putBoolean("blockAiDuringClass", value).apply()

    /** 수업 종료 시 자동으로 AI 정리를 예약 */
    var autoQueueAi: Boolean
        get() = prefs.getBoolean("autoQueueAi", true)
        set(value) = prefs.edit().putBoolean("autoQueueAi", value).apply()

    /** 오늘 수업 노트를 열면 녹음을 자동으로 시작 */
    var autoRecord: Boolean
        get() = prefs.getBoolean("autoRecord", true)
        set(value) = prefs.edit().putBoolean("autoRecord", value).apply()

    /** 손가락 터치는 무시하고 S펜으로만 필기 (손바닥 인식 방지) */
    var penOnly: Boolean
        get() = prefs.getBoolean("penOnly", true)
        set(value) = prefs.edit().putBoolean("penOnly", value).apply()

    /** 칠판 촬영 방식 (SINGLE: 1장+사람 지우기, RESTORE: 여러 장으로 칠판 복원, PLAIN: 그대로) */
    var captureMode: String
        get() = prefs.getString("captureMode", "SINGLE") ?: "SINGLE"
        set(value) = prefs.edit().putString("captureMode", value).apply()

    /** '칠판 복원' 촬영 시 연속 촬영 장수 (많을수록 사람이 가린 부분 복원이 잘 됨) */
    var burstCount: Int
        get() = prefs.getInt("burstCount", 4)
        set(value) = prefs.edit().putInt("burstCount", value.coerceIn(1, 8)).apply()

    /** 사람 제거 후 원본 사진은 보관하지 않음 */
    var keepOriginalPhoto: Boolean
        get() = prefs.getBoolean("keepOriginalPhoto", false)
        set(value) = prefs.edit().putBoolean("keepOriginalPhoto", value).apply()

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = Base64.encodeToString(c.iv, Base64.NO_WRAP)
        val body = Base64.encodeToString(c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        return "$iv:$body"
    }

    private fun decrypt(stored: String): String? = runCatching {
        val (iv, body) = stored.split(":", limit = 2)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        String(c.doFinal(Base64.decode(body, Base64.NO_WRAP)))
    }.getOrNull()

    companion object {
        private const val KEY_API = "apiKeyEnc"
        private const val KEY_SERVER_TOKEN = "serverTokenEnc"
        const val MODE_API = "API"
        const val MODE_CONNECTOR = "CONNECTOR"
        const val DEFAULT_SERVER = "https://studynote.begentgroup.com"
        private const val ALIAS = "studynote_api_key"
    }
}
