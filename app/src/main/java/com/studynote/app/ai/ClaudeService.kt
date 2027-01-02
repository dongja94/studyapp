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

/** AI 에 보낼 입력 조각 */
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
class ClaudeService(apiKey: String, override val model: String) : AiClient {

    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .timeout(Duration.ofMinutes(10))
        .maxRetries(3)
        .build()

    /** 안전 분류기가 거절하면 서버가 다른 모델로 이어 답한다 (Haiku 는 지원하지 않음) */
    private val fallback = !model.startsWith("claude-haiku")

    /**
     * 교재 질문 대화. [context] 는 첫 질문 앞에 붙는 교재 내용(글·그림), [turns] 는 (사용자인가, 글) 차례대로 — 첫째는 사용자의 질문.
     * 답은 받는 대로 [onText] 에 조각으로 흘려 주고, 끝나면 전체 답을 돌려준다.
     */
    override fun chat(system: String, context: List<LectureInput>, turns: List<Pair<Boolean, String>>, onText: (String) -> Unit): String {
        require(turns.isNotEmpty() && turns.first().first)
        val b = MessageCreateParams.builder()
            .model(model)
            .maxTokens(8000L)
            .system(system)
        if (fallback) b.addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01).fallbacksDefault()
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

    override fun structured(system: String, inputs: List<LectureInput>, schema: Map<String, Any>, maxTokens: Long): String {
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
            .apply { if (fallback) addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01).fallbacksDefault() }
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
