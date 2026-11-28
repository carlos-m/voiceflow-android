package com.voiceflow.spike

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val FILE = "voiceflow_prefs"

    const val KEY_LANGUAGE = "asr_language"
    const val KEY_BUBBLE_X = "bubble_x"
    const val KEY_BUBBLE_Y = "bubble_y"
    const val KEY_INSERT_MODE = "insert_mode"
    const val KEY_PILL_EDGE = "pill_edge"
    const val KEY_PILL_Y = "pill_y"
    const val KEY_PILL_OPEN = "pill_open"
    const val KEY_AI_ENABLED = "ai_enabled"
    const val KEY_AI_PROVIDER = "ai_provider"
    const val KEY_AI_MODEL = "ai_model"
    const val KEY_AI_ENDPOINT = "ai_endpoint"
    const val KEY_AI_SESSION = "ai_session"

    /** "es" o "en". sherpa-onnx no acepta "auto": el decoder de Whisper aborta. */
    const val DEFAULT_LANGUAGE = "es"

    /** auto = SET_TEXT y luego PASTE; paste = fuerza PASTE; clipboard = solo copia. */
    const val DEFAULT_INSERT_MODE = "auto"

    const val DEFAULT_AI_ENDPOINT = "https://opencode.ai/inference/go"
    const val DEFAULT_AI_MODEL = "glm-5.3-flash"
    const val DEFAULT_AI_PROVIDER = AiProviders.OPEN_CODE

    fun aiEnabled(context: Context): Boolean {
        return get(context).getBoolean(KEY_AI_ENABLED, false)
    }

    fun setAiEnabled(context: Context, enabled: Boolean) {
        get(context).edit().putBoolean(KEY_AI_ENABLED, enabled).apply()
    }

    fun aiProvider(context: Context): String {
        return get(context).getString(KEY_AI_PROVIDER, DEFAULT_AI_PROVIDER)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_AI_PROVIDER
    }

    fun setAiProvider(context: Context, provider: String) {
        get(context).edit().putString(KEY_AI_PROVIDER, provider.trim().lowercase()).apply()
    }

    fun aiModel(context: Context): String {
        return get(context).getString(KEY_AI_MODEL, DEFAULT_AI_MODEL)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_AI_MODEL
    }

    fun setAiModel(context: Context, model: String) {
        get(context).edit().putString(KEY_AI_MODEL, model.trim()).apply()
    }

    fun aiEndpoint(context: Context): String {
        return get(context).getString(KEY_AI_ENDPOINT, DEFAULT_AI_ENDPOINT)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_AI_ENDPOINT
    }

    fun setAiEndpoint(context: Context, endpoint: String) {
        get(context).edit().putString(KEY_AI_ENDPOINT, endpoint.trim()).apply()
    }

    fun aiSession(context: Context): String {
        val prefs = get(context)
        val existing = prefs.getString(KEY_AI_SESSION, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "ses_" + java.util.UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(KEY_AI_SESSION, created).apply()
        return created
    }

    fun pillEdge(context: Context): String {
        return get(context).getString(KEY_PILL_EDGE, "right") ?: "right"
    }

    fun setPillEdge(context: Context, edge: String) {
        get(context).edit().putString(KEY_PILL_EDGE, edge).apply()
    }

    fun pillY(context: Context): Int = get(context).getInt(KEY_PILL_Y, -1)

    fun savePillY(context: Context, y: Int) {
        get(context).edit().putInt(KEY_PILL_Y, y).apply()
    }

    fun pillOpen(context: Context): Boolean = get(context).getBoolean(KEY_PILL_OPEN, false)

    fun setPillOpen(context: Context, open: Boolean) {
        get(context).edit().putBoolean(KEY_PILL_OPEN, open).apply()
    }

    fun insertMode(context: Context): String {
        return get(context).getString(KEY_INSERT_MODE, DEFAULT_INSERT_MODE) ?: DEFAULT_INSERT_MODE
    }

    fun setInsertMode(context: Context, value: String) {
        get(context).edit().putString(KEY_INSERT_MODE, value).apply()
    }

    fun get(context: Context): SharedPreferences {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun language(context: Context): String {
        val value = get(context).getString(KEY_LANGUAGE, DEFAULT_LANGUAGE) ?: DEFAULT_LANGUAGE
        return if (value.equals("en", ignoreCase = true)) "en" else "es"
    }

    fun setLanguage(context: Context, value: String) {
        get(context).edit().putString(KEY_LANGUAGE, value).apply()
    }

    fun bubbleX(context: Context): Int = get(context).getInt(KEY_BUBBLE_X, -1)
    fun bubbleY(context: Context): Int = get(context).getInt(KEY_BUBBLE_Y, -1)

    fun saveBubble(context: Context, x: Int, y: Int) {
        get(context).edit().putInt(KEY_BUBBLE_X, x).putInt(KEY_BUBBLE_Y, y).apply()
    }
}
