package com.nuvio.tv.core.gemini

internal enum class AiProvider(val label: String, val model: String, val endpoint: String, val keyUrl: String) {
    GEMINI("Gemini", GEMINI_MODEL, "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent", "https://aistudio.google.com/apikey"),
    CLAUDE("Claude", "claude-haiku-4-5", "https://api.anthropic.com/v1/messages", "https://platform.claude.com/settings/keys"),
    OPENAI("OpenAI GPT", "gpt-5.4-mini", "https://api.openai.com/v1/responses", "https://platform.openai.com/api-keys"),
    GROK("Grok", "grok-4.7", "https://api.x.ai/v1/responses", "https://console.x.ai/");

    val id get() = name.lowercase()
}

internal class AiCredential(val provider: AiProvider, val key: String)
