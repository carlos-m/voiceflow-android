package com.voiceflow.spike

/**
 * Presets de proveedores compatibles con la correccion IA de VoiceFlow.
 *
 * Todos usan HTTPS y solo reciben texto. La clave se guarda por proveedor en Android Keystore.
 * El endpoint y el modelo siguen siendo editables: los IDs de modelo cambian con el tiempo y la
 * app incluye un boton para consultar el catalogo real de cada proveedor.
 */
object AiProviders {

    const val OPEN_CODE = "opencode"
    const val GROK = "grok"
    const val OPENAI = "openai"
    const val CLAUDE = "claude"

    data class Preset(
        val id: String,
        val label: String,
        val shortLabel: String,
        val endpoint: String,
        val model: String,
        val keyHint: String,
        val help: String,
        val docsUrl: String,
    )

    val all: List<Preset> = listOf(
        Preset(
            id = OPEN_CODE,
            label = "OpenCode Go",
            shortLabel = "OpenCode",
            endpoint = "https://opencode.ai/inference/go",
            model = "glm-5.3-flash",
            keyHint = "API key de OpenCode Go",
            help = "Requiere un plan Go activo en el workspace de la clave. " +
                "Endpoint: https://opencode.ai/inference/go",
            docsUrl = "https://opencode.ai/docs/go/",
        ),
        Preset(
            id = GROK,
            label = "xAI Grok",
            shortLabel = "Grok",
            endpoint = "https://api.x.ai/v1",
            model = "grok-4.7",
            keyHint = "API key de xAI",
            help = "API compatible con OpenAI. Crea la clave en console.x.ai. " +
                "Endpoint: https://api.x.ai/v1",
            docsUrl = "https://docs.x.ai/developers/models",
        ),
        Preset(
            id = OPENAI,
            label = "OpenAI",
            shortLabel = "OpenAI",
            endpoint = "https://api.openai.com/v1",
            model = "gpt-5.6-luna",
            keyHint = "API key de OpenAI",
            help = "Chat Completions de OpenAI. Crea la clave en platform.openai.com. " +
                "Endpoint: https://api.openai.com/v1",
            docsUrl = "https://platform.openai.com/docs/models",
        ),
        Preset(
            id = CLAUDE,
            label = "Anthropic Claude",
            shortLabel = "Claude",
            endpoint = "https://api.anthropic.com/v1",
            model = "claude-sonnet-4-6",
            keyHint = "API key de Anthropic",
            help = "Messages API de Anthropic (no OpenAI-compatible). " +
                "Crea la clave en console.anthropic.com. Endpoint: https://api.anthropic.com/v1",
            docsUrl = "https://platform.claude.com/docs/en/models/overview",
        ),
    )

    fun byId(id: String?): Preset {
        val normalized = id?.trim()?.lowercase()
        return all.firstOrNull { it.id == normalized } ?: all.first()
    }

    fun isAnthropic(endpoint: String): Boolean {
        return endpoint.contains("anthropic", ignoreCase = true)
    }

    fun isOpenCode(endpoint: String): Boolean {
        return endpoint.contains("opencode.ai", ignoreCase = true)
    }
}
