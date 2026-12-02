package ua.olex.alerts.model

/** Ukrainian names in Latin letters, by the national standard of 2010 (the one used on road signs and passports), so an English screen does not mix scripts. */
object Translit {
    private val map = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "h", 'ґ' to "g", 'д' to "d", 'е' to "e", 'ж' to "zh", 'з' to "z", 'и' to "y", 'і' to "i",
        'й' to "i", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
        'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "shch",
    )
    /** Letters that read differently at the start of a word. */
    private val initial = mapOf('є' to "ye", 'ї' to "yi", 'й' to "y", 'ю' to "yu", 'я' to "ya")
    private val other = mapOf('є' to "ie", 'ї' to "i", 'ю' to "iu", 'я' to "ia")

    fun latin(text: String): String {
        val out = StringBuilder()
        var start = true
        var i = 0
        while (i < text.length) {
            val c = text[i]; val lower = c.lowercaseChar()
            if (lower == 'з' && text.getOrNull(i + 1)?.lowercaseChar() == 'г') { out.append(cased("zgh", c.isUpperCase(), start)); i += 2; start = false; continue }
            val piece = when {
                start && lower in initial -> initial.getValue(lower)
                lower in other -> other.getValue(lower)
                lower in map -> map.getValue(lower)
                lower == 'ь' || lower == '\'' || lower == 'ʼ' || lower == '’' -> ""
                else -> { out.append(c); start = !c.isLetter(); i++; continue }
            }
            out.append(cased(piece, c.isUpperCase(), start)); start = false; i++
        }
        return out.toString()
    }

    private fun cased(piece: String, upper: Boolean, start: Boolean) = if (upper && piece.isNotEmpty()) piece.replaceFirstChar { it.uppercaseChar() } else piece
}
