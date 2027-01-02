package com.studynote.app.ai

/**
 * 앱에서 AI 를 부르는 두 가지 길 (app-ai-integration 스킬, 풀고와 같은 방식).
 *  (1) 커넥터 방식 "ai:<k>" — 사용자의 Claude·ChatGPT·Gemini 앱/웹에 짧은 요청을 넘기면, 그 AI 가 스터디노트 커넥터(MCP)로
 *      서버에 올린 노트를 읽고 정리를 저장한다. 앱은 서버에서 가져온다 (API 요금 없음, 사용자 구독).
 *  (2) API 키 방식 "api:<p>" — 설정에 넣은 Claude·GPT·Gemini API 키로 앱이 직접 부른다 (키는 이 기기에만).
 * 화면은 한 목록(AiChoice)에서 둘을 같이 보여 주고, 고른 값(via)에 따라 같은 기능을 두 길 중 하나로 한다.
 */
data class ApiModel(val id: String, val label: String, val price: String)

data class ApiAi(
    val key: String, val name: String, val icon: String, val vendor: String,
    val keyHint: String, val keyUrl: String, val models: List<ApiModel>,
)

data class ConnectorAi(
    val key: String, val name: String, val icon: String,
    /** Android 앱 패키지: 있으면 그 앱으로 공유한다 */
    val pkg: String,
    /** 주소로 질문을 채워 열 수 있는가 */
    val prefill: Boolean,
    val summary: String, val limits: List<String>, val steps: List<String>, val setupUrl: String,
) {
    /** 웹 주소. prefill 이 되고 짧으면 질문을 채운다 */
    fun webUrl(text: String): String {
        val q = if (prefill && text.isNotEmpty() && text.length <= MAX_PREFILL) android.net.Uri.encode(text) else null
        return when (key) {
            "chatgpt" -> "https://chatgpt.com/" + (q?.let { "?q=$it" } ?: "")
            "gemini" -> "https://gemini.google.com/app"
            else -> "https://claude.ai/new" + (q?.let { "?q=$it" } ?: "")
        }
    }

    companion object { const val MAX_PREFILL = 6000 }
}

object AiProviders {
    // 모델 ID·가격: 각 회사 가격표 (2027년 1월, 풀고 운영 목록과 같음). 가격은 토큰 100만 개당 입력/출력
    val API: List<ApiAi> = listOf(
        ApiAi(
            "claude", "Claude", "🟠", "Anthropic", "sk-ant-...", "https://platform.claude.com/settings/keys",
            listOf(
                ApiModel("claude-sonnet-5-6", "Claude Sonnet 5.6 — 추천, 빠르고 똑똑함", "$2 / $10"),
                ApiModel("claude-opus-5-6", "Claude Opus 5.6 — 가장 똑똑함, 비쌈", "$4 / $20"),
                ApiModel("claude-haiku-5-5", "Claude Haiku 5.5 — 가장 저렴", "$0.10 / $0.50"),
            ),
        ),
        ApiAi(
            "chatgpt", "GPT", "🟢", "OpenAI", "sk-...", "https://platform.openai.com/api-keys",
            listOf(
                ApiModel("gpt-6.2-sol", "GPT-6.2 Sol — 추천, 빠르고 똑똑함", "$2 / $10"),
                ApiModel("gpt-6.3-astra", "GPT-6.3 Astra — 가장 똑똑함, 비쌈", "$8 / $40"),
                ApiModel("gpt-6-luna", "GPT-6 Luna — 가장 저렴", "$0.10 / $0.50"),
            ),
        ),
        ApiAi(
            "gemini", "Gemini", "🔵", "Google", "AIza...", "https://aistudio.google.com/apikey",
            listOf(
                ApiModel("gemini-helium", "Gemini Helium — 추천, 빠르고 똑똑함", "$1.50 / $7.50"),
                ApiModel("gemini-4-carbon", "Gemini 4 Carbon — 가장 똑똑함, 비쌈", "$4 / $20"),
                ApiModel("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite — 가장 저렴", "$0.30 / $2.50"),
            ),
        ),
    )

    val CONNECTOR: List<ConnectorAi> = listOf(
        ConnectorAi(
            "claude", "Claude", "🟠", "com.anthropic.claude", prefill = true,
            summary = "스터디노트 커넥터로 서버에 올린 노트를 직접 보고, 정리를 앱으로 보내 줍니다.",
            limits = listOf("무료 요금제도 커스텀 커넥터를 1개까지 쓸 수 있습니다."),
            steps = listOf(
                "PC 브라우저에서 claude.ai → 맞춤 설정 → 커넥터 를 엽니다.",
                "\"커스텀 커넥터 추가\" 에서 이름은 스터디노트, 주소는 아래 주소를 넣습니다.",
                "연결을 누르고 Begent 계정으로 로그인·허용하면 끝! 태블릿 Claude 앱에서도 바로 쓸 수 있습니다.",
            ),
            setupUrl = "https://claude.ai/customize/connectors",
        ),
        ConnectorAi(
            "chatgpt", "ChatGPT", "🟢", "com.openai.chatgpt", prefill = true,
            summary = "ChatGPT 에 스터디노트를 MCP 서버(앱)로 연결하면 노트를 읽고 정리를 보내 줄 수 있습니다.",
            limits = listOf(
                "쓰기 도구(정리 저장)는 요금제에 따라 막힐 수 있습니다 (Business·Enterprise·Edu 에서만 된다는 보고).",
                "연결은 PC 웹(chatgpt.com)에서 합니다.",
            ),
            steps = listOf(
                "PC 브라우저에서 chatgpt.com → 설정 → 앱(커넥터) 을 엽니다. 없으면 \"고급 → 개발자 모드\" 를 켭니다.",
                "\"사용자 지정 MCP 서버/앱 만들기\" 에서 이름은 스터디노트, 주소는 아래 주소, 인증은 OAuth.",
                "로그인 화면이 나오면 Begent 계정으로 로그인하고 허용합니다.",
            ),
            setupUrl = "https://chatgpt.com/#settings",
        ),
        ConnectorAi(
            "gemini", "Gemini", "🔵", "com.google.android.apps.bard", prefill = false,
            summary = "Gemini 에 스터디노트를 커스텀 앱(MCP)으로 연결하면 노트를 읽고 정리를 보내 줄 수 있습니다.",
            limits = listOf("주소로 질문을 채워 열 수 없어서, 질문을 복사해 두고 Gemini 를 엽니다. 입력창에 붙여넣기 하면 질문이 들어갑니다."),
            steps = listOf(
                "PC 브라우저에서 gemini.google.com → 설정 → 연결된 앱 을 엽니다.",
                "\"커스텀 앱 추가\" 에 아래 주소를 넣습니다.",
                "로그인 화면이 나오면 Begent 계정으로 로그인하고 허용합니다.",
            ),
            setupUrl = "https://gemini.google.com/app",
        ),
    )

    fun api(p: String): ApiAi? = API.firstOrNull { it.key == p }
    fun connector(k: String): ConnectorAi? = CONNECTOR.firstOrNull { it.key == k }
}

/** 한 목록에 같이 보여 주는 선택지. value 는 "api:<p>" 또는 "ai:<k>" */
data class AiChoice(val value: String, val label: String, val detail: String = "") {
    val isApi get() = value.startsWith("api:")
    val key get() = value.substringAfter(':')
}

object Via {
    fun api(value: String?): String? = value?.takeIf { it.startsWith("api:") }?.substringAfter(':')?.takeIf { AiProviders.api(it) != null }
    fun connector(value: String?): String? = value?.takeIf { it.startsWith("ai:") }?.substringAfter(':')?.takeIf { AiProviders.connector(it) != null }
}
