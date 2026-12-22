package com.aiediting.promax2.data

import android.content.Context

/** User settings, including the API configuration used by the AI features. */
class SettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // ---- Image-to-Video API (fal.ai queue protocol) -------------------------------------
    var i2vBaseUrl: String
        get() = prefs.getString("i2v_base", DEFAULT_I2V_BASE) ?: DEFAULT_I2V_BASE
        set(v) = prefs.edit().putString("i2v_base", v.trim().trimEnd('/')).apply()

    var i2vModel: String
        get() = prefs.getString("i2v_model", DEFAULT_I2V_MODEL) ?: DEFAULT_I2V_MODEL
        set(v) = prefs.edit().putString("i2v_model", v.trim().trim('/')).apply()

    var i2vKey: String
        get() = prefs.getString("i2v_key", "") ?: ""
        set(v) = prefs.edit().putString("i2v_key", v.trim()).apply()

    // ---- Speech-to-text API (OpenAI Whisper compatible) ----------------------------------
    var sttBaseUrl: String
        get() = prefs.getString("stt_base", DEFAULT_STT_BASE) ?: DEFAULT_STT_BASE
        set(v) = prefs.edit().putString("stt_base", v.trim().trimEnd('/')).apply()

    var sttModel: String
        get() = prefs.getString("stt_model", DEFAULT_STT_MODEL) ?: DEFAULT_STT_MODEL
        set(v) = prefs.edit().putString("stt_model", v.trim()).apply()

    var sttKey: String
        get() = prefs.getString("stt_key", "") ?: ""
        set(v) = prefs.edit().putString("stt_key", v.trim()).apply()

    // ---- Optional cloud template feed (Supabase-style REST) -----------------------------
    var cloudBaseUrl: String
        get() = prefs.getString("cloud_base", "") ?: ""
        set(v) = prefs.edit().putString("cloud_base", v.trim().trimEnd('/')).apply()

    var cloudAnonKey: String
        get() = prefs.getString("cloud_key", "") ?: ""
        set(v) = prefs.edit().putString("cloud_key", v.trim()).apply()

    // ---- New project defaults ----------------------------------------------------------
    var defaultResolution: ExportResolution
        get() = runCatching { ExportResolution.valueOf(prefs.getString("def_res", "") ?: "") }
            .getOrDefault(ExportResolution.P1080)
        set(v) = prefs.edit().putString("def_res", v.name).apply()

    var defaultAspect: AspectRatio
        get() = runCatching { AspectRatio.valueOf(prefs.getString("def_aspect", "") ?: "") }
            .getOrDefault(AspectRatio.PORTRAIT)
        set(v) = prefs.edit().putString("def_aspect", v.name).apply()

    companion object {
        const val DEFAULT_I2V_BASE = "https://queue.fal.run"
        const val DEFAULT_I2V_MODEL = "fal-ai/ltx-video/image-to-video"
        const val DEFAULT_STT_BASE = "https://api.openai.com"
        const val DEFAULT_STT_MODEL = "whisper-1"
    }
}

