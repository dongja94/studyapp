package com.studynote.app.ai

import android.graphics.Bitmap
import android.util.Base64
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaImageBlockParam
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import java.io.ByteArrayOutputStream
import java.time.Duration

/** Claude 에 보낼 입력 조각 */
sealed interface LectureInput {
    data class Text(val text: String) : LectureInput
    data class Image(val bitmap: Bitmap, val png: Boolean) : LectureInput
}

class AiRefusedException(msg: String) : Exception(msg)

/**
 * Claude API 호출 (공식 anthropic-java SDK).
 *  - 필기 페이지 이미지 + 칠판 사진 + 녹음 전사본을 한 번에 보내 정리/요약/퀴즈를 JSON 으로 받는다.
 *  - 출력은 JSON 스키마(structured outputs)로 강제해 파싱 오류를 막는다.
 *  - 안전 분류기로 거절될 경우 서버 측 fallback 모델로 자동 재시도(fallbacks: default).
 */
class ClaudeService(apiKey: String, private val model: String) {

    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .timeout(Duration.ofMinutes(10))
        .maxRetries(3)
        .build()

    /** 수업 전체 정리. 반환값은 LECTURE_SCHEMA 를 따르는 JSON 문자열 */
    fun summarizeLecture(inputs: List<LectureInput>): String =
        run(SYSTEM_PROMPT, inputs + LectureInput.Text(LECTURE_INSTRUCTION), Schemas.lecture(), 32000L)

    /** 기존 정리를 바탕으로 새 문제 추가 출제 */
    fun moreQuiz(summaryJson: String, existingQuestions: List<String>, count: Int, difficulty: String): String {
        val prompt = buildString {
            appendLine("다음은 한 수업의 AI 정리 결과(JSON)입니다.")
            appendLine("<lecture_summary>"); appendLine(summaryJson); appendLine("</lecture_summary>")
            appendLine("이미 출제된 문제들 (중복 금지):")
            existingQuestions.forEach { appendLine("- $it") }
            appendLine()
            appendLine("이 수업 내용으로 난이도 '$difficulty' 문제를 ${count}개 새로 출제하세요. 객관식과 단답형을 섞고, 단순 암기보다 이해·적용을 묻는 문제를 포함하세요.")
        }
        return run(SYSTEM_PROMPT, listOf(LectureInput.Text(prompt)), Schemas.quizOnly(), 16000L)
    }

    /**
     * 교재 질문 대화. [context] 는 첫 질문 앞에 붙는 교재 내용(글·그림), [turns] 는 (사용자인가, 글) 차례대로 — 첫째는 사용자의 질문.
     * 답은 받는 대로 [onText] 에 조각으로 흘려 주고, 끝나면 전체 답을 돌려준다.
     */
    fun ask(system: String, context: List<LectureInput>, turns: List<Pair<Boolean, String>>, onText: (String) -> Unit): String {
        require(turns.isNotEmpty() && turns.first().first)
        val b = MessageCreateParams.builder()
            .model(model)
            .maxTokens(8000L)
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
            .fallbacksDefault()
            .system(system)
        turns.forEachIndexed { i, (user, text) ->
            when {
                i == 0 -> b.addUserMessageOfContentBlockParams(blocksOf(context + LectureInput.Text(text)))
                user -> b.addUserMessage(text)
                else -> b.addAssistantMessage(text)
            }
        }
        val all = StringBuilder()
        var stopReason: BetaStopReason? = null
        client.beta().messages().createStreaming(b.build()).use { stream ->
            stream.stream().forEach { event ->
                event.contentBlockDelta().ifPresent { d -> d.delta().text().ifPresent { all.append(it.text()); onText(it.text()) } }
                event.messageDelta().ifPresent { d -> d.delta().stopReason().ifPresent { stopReason = it } }
            }
        }
        if (stopReason == BetaStopReason.REFUSAL && all.isBlank()) throw AiRefusedException("AI가 이 질문에 답하지 않았습니다.")
        return all.toString()
    }

    private fun blocksOf(inputs: List<LectureInput>): List<BetaContentBlockParam> = inputs.map { input ->
        when (input) {
            is LectureInput.Text -> BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(input.text).build())
            is LectureInput.Image -> BetaContentBlockParam.ofImage(
                BetaImageBlockParam.builder()
                    .source(
                        BetaBase64ImageSource.builder()
                            .data(encode(input.bitmap, input.png))
                            .mediaType(if (input.png) BetaBase64ImageSource.MediaType.IMAGE_PNG else BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                            .build()
                    ).build()
            )
        }
    }

    private fun run(system: String, inputs: List<LectureInput>, schema: Map<String, Any>, maxTokens: Long): String {
        val blocks = inputs.map { input ->
            when (input) {
                is LectureInput.Text -> BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(input.text).build())
                is LectureInput.Image -> BetaContentBlockParam.ofImage(
                    BetaImageBlockParam.builder()
                        .source(
                            BetaBase64ImageSource.builder()
                                .data(encode(input.bitmap, input.png))
                                .mediaType(if (input.png) BetaBase64ImageSource.MediaType.IMAGE_PNG else BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                                .build()
                        ).build()
                )
            }
        }

        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(maxTokens)
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
            .fallbacksDefault()
            .system(system)
            .outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.HIGH)
                    .format(
                        BetaJsonOutputFormat.builder()
                            .schema(BetaJsonOutputFormat.Schema.builder().apply {
                                schema.forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v)) }
                            }.build())
                            .build()
                    )
                    .build()
            )
            .addUserMessageOfContentBlockParams(blocks)
            .build()

        // 출력이 길 수 있으므로 스트리밍으로 받는다 (HTTP 타임아웃 방지).
        // 응답 도중 안전 분류기가 거절하면 서버가 같은 스트림에서 fallback 모델로 이어서 답한다:
        // [부분 텍스트] [fallback 블록] [이어지는 텍스트] 형태이므로 fallback 경계를 기록해 둔다.
        val all = StringBuilder()
        var afterFallback = StringBuilder()
        var sawFallback = false
        var stopReason: BetaStopReason? = null
        client.beta().messages().createStreaming(params).use { stream ->
            stream.stream().forEach { event ->
                event.contentBlockStart().ifPresent { s ->
                    if (s.contentBlock().isFallback()) { sawFallback = true; afterFallback = StringBuilder() }
                }
                event.contentBlockDelta().ifPresent { d ->
                    d.delta().text().ifPresent { all.append(it.text()); afterFallback.append(it.text()) }
                }
                event.messageDelta().ifPresent { d -> d.delta().stopReason().ifPresent { stopReason = it } }
            }
        }
        when (stopReason) {
            BetaStopReason.REFUSAL -> throw AiRefusedException("AI가 이 내용의 처리를 거절했습니다.")
            BetaStopReason.MAX_TOKENS -> throw IllegalStateException("AI 응답이 너무 길어 잘렸습니다. 페이지를 나눠 다시 시도하세요.")
        }
        // 일반적으로는 전체 텍스트가 곧 JSON. fallback 이 있었다면 이어붙인 결과와 fallback 이후 결과 중 유효한 JSON 을 고른다.
        val candidates = if (sawFallback) listOf(all.toString(), afterFallback.toString()) else listOf(all.toString())
        return candidates.firstOrNull { runCatching { org.json.JSONObject(it) }.isSuccess }
            ?: throw IllegalStateException("AI 응답을 해석하지 못했습니다. 다시 시도해 주세요.")
    }

    private fun encode(bmp: Bitmap, png: Boolean): String {
        val out = ByteArrayOutputStream()
        bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        const val MAX_IMAGE_EDGE = 1568

        val SYSTEM_PROMPT = """
            당신은 학생의 수업 노트를 정리해 주는 학습 도우미입니다.
            입력으로 (1) 학생이 태블릿에 손으로 쓴 필기 페이지 이미지(키보드로 입력한 텍스트 위에 펜으로 첨삭한 페이지도 있음), (2) 칠판 사진, (3) 학생이 교재(ebook) 위에 펜으로 밑줄·형광펜·메모를 한 부분(원문 텍스트와 표기 모습 이미지), (4) 수업 녹음의 음성 전사본(타임스탬프 포함)이 주어집니다.
            교재 표기는 학생이 중요하다고 여긴 부분이니, 녹음·필기에서 같은 내용을 다룬 곳과 연결하고 정리에서 강조하세요.
            각 필기 페이지와 사진에는 그것이 작성/촬영된 녹음 시간대가 표시되어 있으니, 같은 시간대의 설명과 필기를 서로 연결해서 이해하세요.
            음성 전사본에는 인식 오류가 있을 수 있으니 필기·칠판 내용과 문맥으로 바로잡으세요.
            필기를 읽을 수 없거나 내용이 불확실하면 지어내지 말고 '(판독 불가)' 또는 '확인 필요'라고 표시하세요.
            모든 결과는 한국어로, 학생이 시험 공부에 바로 쓸 수 있게 명확하고 구조적으로 작성하세요.
            수식은 LaTeX 대신 읽기 쉬운 일반 텍스트 표기(예: x^2, √2, ∫)를 쓰세요.
        """.trimIndent()

        val LECTURE_INSTRUCTION = """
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
}

/** structured outputs 용 JSON 스키마 (모든 object 는 additionalProperties=false + required 전체) */
object Schemas {
    private fun obj(vararg props: Pair<String, Any>): Map<String, Any> = mapOf(
        "type" to "object",
        "properties" to mapOf(*props),
        "required" to props.map { it.first },
        "additionalProperties" to false,
    )
    private fun arr(items: Any) = mapOf("type" to "array", "items" to items)
    private val str = mapOf("type" to "string")
    private val int = mapOf("type" to "integer")

    private val quizItem = obj(
        "type" to mapOf("type" to "string", "enum" to listOf("multiple_choice", "short_answer")),
        "question" to str,
        "choices" to arr(str),
        "answerIndex" to int,
        "answer" to str,
        "explanation" to str,
        "difficulty" to mapOf("type" to "string", "enum" to listOf("쉬움", "보통", "어려움")),
    )

    fun lecture(): Map<String, Any> = obj(
        "title" to str,
        "summary" to str,
        "keyPoints" to arr(obj("point" to str, "detail" to str)),
        "terms" to arr(obj("term" to str, "definition" to str)),
        "pageNotes" to arr(obj("page" to int, "text" to str)),
        "boardNotes" to arr(obj("photo" to int, "text" to str)),
        "bookNotes" to arr(obj("book" to str, "quote" to str, "note" to str)),
        "flashcards" to arr(obj("front" to str, "back" to str)),
        "quiz" to arr(quizItem),
        "reviewTips" to str,
        "unclearParts" to arr(str),
    )

    fun quizOnly(): Map<String, Any> = obj("quiz" to arr(quizItem))
}
