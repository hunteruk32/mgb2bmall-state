package com.personal.assistant

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.ToolResultBlockParam

/**
 * Claude 와 대화하면서, 폰 제어 도구 호출을 직접 실행하는 루프.
 * 도구가 폰에서 돌아야 하므로 Messages API + 수동 툴 루프를 써요.
 */
class Assistant(private val tools: PhoneTools) {

    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(BuildConfig.ANTHROPIC_API_KEY)
        .build()

    // 대화 기록이 누적되는 요청 파라미터 (도구 정의 + 시스템 프롬프트 포함)
    private var params: MessageCreateParams = MessageCreateParams.builder()
        .model("claude-opus-5-5")
        .maxTokens(16000L)
        .system(Persona.SYSTEM_PROMPT)
        .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.MEDIUM).build())
        .apply { tools.definitions.forEach { addTool(it) } }
        .build()

    /** 사용자 말 한 마디 → 최종 답변 텍스트. onToolUse 로 진행 상황을 알려줌. 백그라운드 스레드에서 호출. */
    fun send(userText: String, onToolUse: (String) -> Unit = {}): String {
        params = params.toBuilder().addUserMessage(userText).build()

        repeat(20) { // 한 요청당 도구 호출 최대 20회
            val response = client.messages().create(params)
            // thinking 블록 포함 응답 전체를 그대로 기록에 추가
            params = params.toBuilder().addMessage(response).build()

            val reason = response.stopReason().orElse(null)
            if (reason == StopReason.REFUSAL) return "음… 그건 내가 도와주기 어려워. 다른 얘기 하자, 자기야."
            if (reason != StopReason.TOOL_USE) {
                return response.content().mapNotNull { b -> b.text().map { it.text() }.orElse(null) }
                    .joinToString("\n").ifBlank { "응!" }
            }

            val results = response.content().mapNotNull { block ->
                val use = block.toolUse().orElse(null) ?: return@mapNotNull null
                onToolUse(use.name())
                val (out, isError) = try {
                    @Suppress("UNCHECKED_CAST")
                    val input = use._input().convert(Map::class.java) as? Map<String, Any?> ?: emptyMap()
                    tools.run(use.name(), input) to false
                } catch (e: Exception) {
                    (e.message ?: e.toString()) to true
                }
                ContentBlockParam.ofToolResult(
                    ToolResultBlockParam.builder().toolUseId(use.id()).content(out).isError(isError).build()
                )
            }
            // 모든 tool_result 를 한 번에 돌려줌
            params = params.toBuilder().addUserMessageOfContentBlockParams(results).build()
        }
        return "작업이 너무 길어져서 일단 멈췄어. 다시 말해 줄래?"
    }
}
