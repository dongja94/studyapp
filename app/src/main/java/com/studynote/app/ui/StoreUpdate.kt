package com.studynote.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Begent Store 업데이트 확인 (storeweb docs/UPDATE_API.md, v1).
 * 앱이 실행될 때 한 번 스토어의 Android 최신 버전을 묻고, 더 높은 버전이 있으면 대화상자를 띄운다.
 * "업데이트" → 시스템 브라우저로 스토어 앱 페이지(page_url). 네트워크 오류·404 등 실패는 조용히 무시한다.
 */
object StoreUpdate {
    private const val STORE = "https://store.begentgroup.com"
    private const val SLUG = "app-b3e888"          // 스토어의 '스터디노트'

    data class Update(val version: String, val notes: String, val pageUrl: String)

    /** 프로세스당 한 번만 묻는다 (화면 회전·재구성 때 다시 묻지 않게) */
    @Volatile private var checked = false

    fun currentVersion(ctx: Context): String? = runCatching {
        val pm = ctx.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.getPackageInfo(ctx.packageName, 0)
        info.versionName
    }.getOrNull()

    /** 새 버전이 있으면 그 정보, 없거나 실패하면 null */
    suspend fun check(ctx: Context): Update? = withContext(Dispatchers.IO) {
        if (checked) return@withContext null
        checked = true
        val current = currentVersion(ctx) ?: return@withContext null
        try {
            val url = URL("$STORE/api/v1/apps/$SLUG/version?platform=android&current=" + URLEncoder.encode(current, "UTF-8"))
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000; readTimeout = 5000
                setRequestProperty("accept", "application/json")
            }
            try {
                if (conn.responseCode != 200) return@withContext null
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val latest = json.optJSONObject("latest") ?: return@withContext null
                val version = latest.optString("version")
                // 서버가 계산한 update_available 을 쓰고, 혹시 빠졌으면 같은 규칙(§3)으로 직접 비교한다
                val newer = if (json.has("update_available")) json.optBoolean("update_available") else isNewer(version, current)
                if (!newer || version.isBlank()) return@withContext null
                Update(
                    version = version,
                    notes = latest.optString("notes"),
                    pageUrl = latest.optString("page_url").ifBlank { json.optString("page_url").ifBlank { "$STORE/app/$SLUG" } },
                )
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    /** 규격서 §3 의 버전 비교: latest 가 current 보다 높으면 true */
    fun isNewer(latest: String, current: String): Boolean {
        fun norm(v: String) = v.trim().removePrefix("v").removePrefix("V").trim()
        val a = norm(latest); val b = norm(current)
        val re = Regex("^\\d+(\\.\\d+)*")
        val ma = re.find(a); val mb = re.find(b)
        if (ma == null || mb == null) return a != b
        val na = ma.value.split('.').map { it.toLongOrNull() ?: 0L }
        val nb = mb.value.split('.').map { it.toLongOrNull() ?: 0L }
        for (i in 0 until maxOf(na.size, nb.size)) {
            val x = na.getOrElse(i) { 0L }; val y = nb.getOrElse(i) { 0L }
            if (x != y) return x > y
        }
        val sa = a.substring(ma.value.length); val sb = b.substring(mb.value.length)
        if (sa == sb) return false
        if (sa.isEmpty()) return true      // 접미사 없는 쪽이 최신 (1.0.0 > 1.0.0-beta)
        if (sb.isEmpty()) return false
        return naturalCompare(sa, sb) > 0
    }

    /** 숫자를 인식하는 문자열 비교 (-beta.10 > -beta.2) */
    private fun naturalCompare(a: String, b: String): Int {
        val ta = Regex("\\d+|\\D+").findAll(a).map { it.value }.toList()
        val tb = Regex("\\d+|\\D+").findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(ta.size, tb.size)) {
            val x = ta[i]; val y = tb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) (x.toBigInteger()).compareTo(y.toBigInteger()) else x.compareTo(y)
            if (c != 0) return c
        }
        return ta.size.compareTo(tb.size)
    }

    fun openInBrowser(ctx: Context, url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(ctx, "브라우저를 열 수 없습니다: $url", Toast.LENGTH_LONG).show()
        }
    }
}

/** 앱 시작 때 스토어 새 버전 확인 → 있으면 대화상자 */
@Composable
fun StoreUpdateCheck() {
    val ctx = LocalContext.current
    var update by remember { mutableStateOf<StoreUpdate.Update?>(null) }
    LaunchedEffect(Unit) { update = StoreUpdate.check(ctx.applicationContext) }
    val u = update ?: return
    val current = remember { StoreUpdate.currentVersion(ctx).orEmpty() }
    AlertDialog(
        onDismissRequest = { update = null },
        title = { Text("새 버전 ${u.version}") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text("Begent Store 에 새 버전이 나왔습니다. (지금 버전 $current)")
                if (u.notes.isNotBlank()) {
                    Text("변경 사항", style = MaterialTheme.typography.labelLarge, modifier = Modifier.heightIn(min = 0.dp))
                    Text(u.notes, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "확인을 누르면 브라우저로 스토어의 다운로드 페이지가 열립니다.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                )
            }
        },
        confirmButton = { Button(onClick = { update = null; StoreUpdate.openInBrowser(ctx, u.pageUrl) }) { Text("확인") } },
        dismissButton = { TextButton(onClick = { update = null }) { Text("나중에") } },
    )
}
