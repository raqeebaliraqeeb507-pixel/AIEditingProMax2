package com.aiediting.promax2.ai

/** One-tap caption script presets. [language] is the ISO-639-1 hint sent to the transcription API. */
enum class CaptionPreset(val label: String, val language: String, val roman: Boolean, val font: Int) {
    ENGLISH("English", "en", false, 0),
    URDU("Urdu Nastaliq", "ur", false, 1),
    ROMAN_URDU("Roman Urdu", "ur", true, 0)
}

/** Caption look. Maps to [com.aiediting.promax2.data.OverlayClip.style]. */
enum class CaptionStyle(val label: String, val style: Int) {
    CLEAN("Clean", 0),
    POP("Pop", 1),
    GLOW("Glow", 2)
}

/**
 * Rule-based Urdu (Arabic script) to Roman Urdu. Urdu text omits short vowels, so the output is a
 * readable approximation (e.g. "kya hal hy") rather than perfect spelling.
 */
object UrduRoman {
    private val MAP = mapOf(
        'ا' to "a", 'آ' to "aa", 'ب' to "b", 'پ' to "p", 'ت' to "t", 'ٹ' to "t", 'ث' to "s", 'ج' to "j",
        'چ' to "ch", 'ح' to "h", 'خ' to "kh", 'د' to "d", 'ڈ' to "d", 'ذ' to "z", 'ر' to "r", 'ڑ' to "r",
        'ز' to "z", 'ژ' to "zh", 'س' to "s", 'ش' to "sh", 'ص' to "s", 'ض' to "z", 'ط' to "t", 'ظ' to "z",
        'ع' to "a", 'غ' to "gh", 'ف' to "f", 'ق' to "q", 'ک' to "k", 'گ' to "g", 'ل' to "l", 'م' to "m",
        'ن' to "n", 'ں' to "n", 'و' to "o", 'ہ' to "h", 'ھ' to "h", 'ء' to "", 'ی' to "i", 'ے' to "e",
        'ئ' to "i", 'ؤ' to "o", 'ۃ' to "t", 'ي' to "i", 'ك' to "k", '،' to ",", '۔' to ".", '؟' to "?",
        '٠' to "0", '١' to "1", '٢' to "2", '٣' to "3", '٤' to "4", '٥' to "5", '٦' to "6", '٧' to "7",
        '٨' to "8", '٩' to "9", '۰' to "0", '۱' to "1", '۲' to "2", '۳' to "3", '۴' to "4", '۵' to "5",
        '۶' to "6", '۷' to "7", '۸' to "8", '۹' to "9"
    )

    fun convert(text: String): String {
        val sb = StringBuilder()
        for (ch in text) {
            val m = MAP[ch]
            when {
                m != null -> sb.append(m)
                ch in '\u064B'..'\u065F' || ch == '\u0670' -> Unit // diacritics
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }
}
