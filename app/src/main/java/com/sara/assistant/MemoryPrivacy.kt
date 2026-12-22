package com.sara.assistant

/** Local rules: secrets kabhi save nahi; sensitive sirf user ke UI confirmation se. */
object MemoryPrivacy {
    enum class Level { OK, SENSITIVE, SECRET }

    private val secretFormats = listOf(
        Regex("\\bsk-[A-Za-z0-9_-]{16,}"), Regex("\\bAIza[A-Za-z0-9_-]{20,}"),
        Regex("\\b(ghp|gho|ghs|ghu)_[A-Za-z0-9]{20,}"), Regex("\\bgithub_pat_[A-Za-z0-9_]{20,}"),
        Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\."), Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
        Regex("\\bBearer\\s+[A-Za-z0-9._-]{16,}", RegexOption.IGNORE_CASE)
    )
    private val secretWords = Regex(
        "(?i)(\\bpass\\s?word\\b|\\bpass\\s?code\\b|\\bpasswd\\b|\\botp\\b|\\bcvv\\b|\\bapi[ _-]?key\\b|\\bsecret[ _-]?key\\b|" +
            "\\bprivate key\\b|\\b(access|auth|bearer) token\\b|\\bpin( code| number)?\\b|پاس ?ورڈ|पासवर्ड|او ٹی پی|پن کوڈ)")
    private val valueHint = Regex("(?i)(\\d{3,}|[:=]|\\b(is|hai|h)\\b|ہے|है)")
    private val longToken = Regex("\\b(?=[A-Za-z0-9_-]*[A-Z])(?=[A-Za-z0-9_-]*[a-z])(?=[A-Za-z0-9_-]*\\d)[A-Za-z0-9_-]{28,}\\b")
    private val cardLike = Regex("\\b\\d(?:[ -]?\\d){12,18}\\b")
    private val sensitive = Regex(
        "(?i)\\b(health|disease|diagnos\\w*|illness|bimari|beemari|medicine|dawa|depression|anxiety|pregnan\\w*|hiv|cancer|diabetes|" +
            "religion|mazhab|firqa|sect|political|party|vote|gay|lesbian|sexual|salary|tankhwah|income|loan|qarz|debt|bank|iban|" +
            "account number|bimaari|tanha|qarza|sehat|cnic|passport|aadhaar|ssn|address|ghar ka pata|phone number|mobile number|criminal|police case)\\b")
    private val phone = Regex("(\\+\\d{10,14}|\\b0\\d{10}\\b)")

    private val sensitiveUrdu = listOf("بیماری", "دوائی", "ذیابیطس", "کینسر", "تنخواہ", "قرض", "مذہب", "فرقہ", "ووٹ", "شناختی کارڈ", "پتہ")

    fun classify(text: String): Level {
        if (secretFormats.any { it.containsMatchIn(text) } || longToken.containsMatchIn(text)) return Level.SECRET
        if (secretWords.containsMatchIn(text) && valueHint.containsMatchIn(text)) return Level.SECRET
        if (cardLike.findAll(text).any { luhn(it.value.filter { c -> c.isDigit() }) }) return Level.SECRET
        if (sensitiveUrdu.any { text.contains(it) } || sensitive.containsMatchIn(text) || phone.containsMatchIn(text)) return Level.SENSITIVE
        return Level.OK
    }

    private fun luhn(d: String): Boolean {
        var sum = 0
        for ((i, c) in d.reversed().withIndex()) {
            var n = c - '0'
            if (i % 2 == 1) { n *= 2; if (n > 9) n -= 9 }
            sum += n
        }
        return d.length in 13..19 && sum % 10 == 0
    }
}

/** Text mode (jahan tools nahi) ke liye: "yaad rakhna ...", "remember this". */
object MemoryCapture {
    private val command = Regex(
        "(?i)^\\s*(?:please\\s+|plz\\s+|aira[,:]?\\s+|ultron[,:]?\\s+)*" +
            "(?:remember(?:\\s+(?:this|that))?(?:\\s+for\\s+later)?|don'?t\\s+forget(?:\\s+(?:this|that))?|" +
            "save\\s+(?:this|that)(?:\\s+for\\s+(?:later|our\\s+next\\s+conversation))?|keep\\s+(?:this|that)\\s+in\\s+(?:your\\s+)?memory|" +
            "store\\s+(?:this|that)(?:\\s+for\\s+our\\s+next\\s+conversation)?|" +
            "(?:(?:ye|yeh|isay|isko)\\s+)?yaad\\s+(?:rakhna|rakho|rakh\\s?lo|kar\\s?lo)(?:\\s+(?:ke|ki|k))?|یاد رکھ(?:نا|و|یں)?(?: کہ)?)" +
            "(?![\\p{L}])[\\s:,.\\-–—]*")
    private val trailing = Regex("(?i)[\\s,.\\-–—]+(?:(?:ye|yeh|isay|isko)\\s+)?yaad\\s+(?:rakhna|rakho|rakh\\s?lo|kar\\s?lo)\\s*[.!]*$")
    private val question = Regex("(?i)^(when|what|who|where|why|how|do you|did|kab|kya)\\b")

    /** null = remember ka hukm nahi. "" = hukm hai magar mawaad pichle message mein. */
    fun explicit(text: String): String? {
        command.find(text)?.let { m ->
            val rest = text.substring(m.range.last + 1).trim()
            return if (question.containsMatchIn(rest)) null else rest
        }
        trailing.find(text)?.let { return text.substring(0, it.range.first).trim() }
        return null
    }

    private val preference = Regex("(?i)\\b(i (really )?(like|love|prefer|hate)|my favou?rite|my goal is|mujhe .{2,60} pasand|meri pasand|mera goal)\\b")

    /** Mode B: sirf tajweez; save user ke confirm karne par hi hota hai. */
    fun suggestion(text: String): String? {
        val t = text.trim()
        if (t.length !in 8..200 || t.endsWith("?") || !preference.containsMatchIn(t)) return null
        return if (MemoryPrivacy.classify(t) == MemoryPrivacy.Level.OK) t else null
    }
}
