package com.studynote.app.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 앱 설정. Claude API 키는 Android Keystore(AES-GCM)로 암호화해서 저장한다.
 */
class AppSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var apiKey: String
        get() = prefs.getString(KEY_API, null)?.let { decrypt(it) } ?: ""
        set(value) {
            prefs.edit().putString(KEY_API, if (value.isBlank()) null else encrypt(value.trim())).apply()
        }

    var model: String
        get() = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString("model", value.ifBlank { DEFAULT_MODEL }).apply()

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
        const val DEFAULT_MODEL = "claude-opus-5-5"
        private const val KEY_API = "apiKeyEnc"
        private const val ALIAS = "studynote_api_key"
    }
}
