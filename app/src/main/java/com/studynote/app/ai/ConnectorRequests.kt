package com.studynote.app.ai

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.studynote.app.settings.AppSettings

/**
 * 커넥터 방식: AI 앱에 넘길 짧은 요청 글. 어떤 스터디노트 MCP 도구로 읽고(list_notes, get_note, get_summary)
 * 어떤 쓰기 도구로 결과를 보낼지(save_summary, add_quiz) 이름을 넣는다.
 */
object ConnectorPrompts {
    /**
     * 커넥터 로그인 계정(관리 계정)을 정했으면 요청 글 끝에 내 ID 를 붙인다.
     * 그 계정으로 연결한 AI 가 도구에 user=내 ID 를 넘겨 내 노트를 찾는다.
     */
    fun withMyId(s: AppSettings, prompt: String): String = withMyId(prompt, s.connectorManager, s.serverUsername)

    fun withMyId(prompt: String, manager: String, myId: String): String =
        if (manager.isNotBlank() && myId.isNotBlank())   // manager: 관리 계정들 (쉼표)
            "$prompt\n\n[스터디노트 ID: $myId] 스터디노트 커넥터 도구를 부를 때마다 user:\"$myId\" 를 꼭 넣어 줘."
        else prompt

    /** 정리를 기다리는 노트 모두 정리 */
    fun summarize(s: AppSettings) = summarize(s.connectorManager, s.serverUsername)

    fun summarize(manager: String, myId: String) = withMyId(
        "스터디노트에서 정리를 기다리는 노트를 모두 정리해 줘. 스터디노트 커넥터의 list_notes 로 노트를 찾고, " +
            "get_note 로 자료(이미지 포함)를 끝까지 받은 뒤 save_summary 로 저장해 줘.",
        manager, myId,
    )

    /** 문제 더 만들기 (서버에 요청을 남긴 뒤) */
    fun moreQuiz(s: AppSettings, subject: String, title: String, date: String, count: Int, difficulty: String) = withMyId(
        s,
        "스터디노트의 '$subject · $title' ($date) 노트에 문제 더 만들기 요청을 남겼어. 스터디노트 커넥터의 list_notes 로 그 노트를 찾고, " +
            "get_summary 로 기존 정리와 문제를 본 뒤 겹치지 않게 난이도 '$difficulty' 문제 ${count}개를 add_quiz 로 더해 줘.",
    )
}

/** 고른 AI 앱·웹으로 요청 글을 넘긴다. 어느 경우든 먼저 클립보드에 복사해 둔다 */
object AiSend {
    enum class Outcome { APP, WEB, PASTE, NEED_HINT }

    fun copy(ctx: Context, text: String) {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("스터디노트 요청", text))
    }

    /** NEED_HINT 면 화면이 붙여넣기 안내를 띄운 뒤 [openWeb] 한다 */
    fun send(ctx: Context, k: String, prompt: String): Outcome {
        val ai = AiProviders.connector(k) ?: return Outcome.NEED_HINT
        copy(ctx, prompt)
        // 그 AI 앱이 있으면 앱으로 공유 (입력창에 글이 들어간다)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, prompt)
            .setPackage(ai.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(share); return Outcome.APP } catch (_: ActivityNotFoundException) {}
        if (ai.prefill && prompt.length <= ConnectorAi.MAX_PREFILL) { openWeb(ctx, k, prompt); return Outcome.WEB }
        if (AppSettings(ctx).pasteHintSkipped(k)) { openWeb(ctx, k, ""); return Outcome.PASTE }
        return Outcome.NEED_HINT
    }

    fun openWeb(ctx: Context, k: String, prompt: String) {
        val ai = AiProviders.connector(k) ?: return
        open(ctx, ai.webUrl(prompt))
    }

    fun open(ctx: Context, url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {}
    }

    fun message(k: String, o: Outcome): String {
        val name = AiProviders.connector(k)?.name ?: "AI"
        return when (o) {
            Outcome.APP -> "$name 앱으로 보냈습니다. 안 보이면 입력창에 붙여넣으세요 (복사해 두었습니다)"
            Outcome.WEB -> "$name 를 열었습니다. 보내기를 누르세요"
            Outcome.PASTE -> "요청을 복사해 두었습니다. $name 입력창에 붙여넣고 보내세요"
            Outcome.NEED_HINT -> ""
        }
    }
}
