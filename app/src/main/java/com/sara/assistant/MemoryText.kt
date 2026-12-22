package com.sara.assistant

import java.text.Normalizer
import java.util.Calendar

/**
 * Urdu script + Roman Urdu + English ko ek jaise "terms" mein badalta hai.
 * Ye lexicon + transliteration hai, vector/semantic embedding NAHI.
 */
object MemoryText {
    fun norm(s: String): String {
        val x = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
        val b = StringBuilder(x.length)
        for (c in x) {
            when (c) {
                in '\u064B'..'\u065F', '\u0670', '\u0640', '\u200C', '\u200D', '\u200E', '\u200F' -> {}
                'ي', 'ى' -> b.append('ی')
                'ك' -> b.append('ک')
                'ه', 'ة', 'ۃ' -> b.append('ہ')
                'أ', 'إ', 'ٱ' -> b.append('ا')
                in '۰'..'۹' -> b.append('0' + (c - '۰'))
                else -> b.append(c)
            }
        }
        return b.toString().replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim()
    }

    private val stop: Set<String> = norm(
        "hai hain ka ki ke ko se ne me mein main mai kya tha thi the maine mujhe mujhy tum aap wo woh ye yeh is us a an of to and did do i you my " +
        "we our about when what that this ho hoon hun hu kuch koi yaad remember are was it in on for with can please tell humne hum mera meri mere " +
        "hamara hamari kaun konsa konsi kaunsa kaunsi kon si sa which who how does am karta karti karte kar tha bhi aur par or so be " +
        "ہے ہیں کا کی کے کو سے نے میں مجھے کون سی سا سے کیا تھا تھی تھے کرتا کرتی کرتے ہوں ہو یہ وہ اور پر بھی کوئی کچھ میرا میری میرے آپ تم ہم ہمارا ہماری ایک تو کہ"
    ).split(' ').toSet()

    /** pehla lafz = concept, baqi us ke likhne ke tareeqe. */
    private val groups = listOf(
        "tea chai chay chaye chaai چائے چاے ٹی", "coffee kafi qahwa کافی قہوہ", "green sabz گرین سبز", "black kala kali کالا کالی",
        "like likes liked love loves pasand prefer prefers favourite favorite pasandida پسند پسندیدہ محبت",
        "dislike hate hates napasand nafrat ناپسند نفرت", "not nahi nahin nai never dont نہیں نہ",
        "food khana khaana کھانا", "water pani paani پانی", "milk doodh dudh دودھ", "sugar cheeni chini shakar چینی شکر",
        "name naam nam نام", "city shehar sheher shahar شہر", "house home ghar گھر", "live lives rehta rehti rahta rahti رہتا رہتی",
        "work job kaam naukri کام نوکری", "project projects منصوبہ پروجیکٹ", "file files فائل فائلیں",
        "brother bhai بھائی", "sister behan behen bahan بہن", "friend dost دوست", "mother ammi amma maa mom امی ماں", "father abbu abba baap dad ابو والد",
        "wife biwi بیوی", "husband shohar شوہر", "son beta بیٹا", "daughter beti بیٹی",
        "birthday salgirah سالگرہ", "meeting mulaqat ملاقات میٹنگ", "goal maqsad مقصد ہدف", "plan irada منصوبہ ارادہ",
        "promise waada wada وعدہ", "decision decide decided faisla فیصلہ", "tomorrow kal کل", "today aaj آج", "morning subah صبح", "night raat رات",
        "phone mobile fone فون موبائل", "car gari gaari گاڑی", "color colour rang رنگ", "book kitab کتاب", "game khel کھیل",
        "answer jawab جواب", "short mukhtasar chota chhota مختصر چھوٹا", "memory yaaddasht یادداشت", "test ٹیسٹ", "bug masla mushkil مسئلہ",
        "pending baqi baaki باقی", "done mukammal مکمل", "next agla اگلا", "last aakhri pichla pichli آخری پچھلا"
    )
    private val concept: Map<String, String> = buildMap {
        for (g in groups) { val w = norm(g).split(' '); for (v in w) putIfAbsent(v, w[0]) }
    }

    private val urduLetters = mapOf('ب' to "b", 'پ' to "p", 'ت' to "t", 'ٹ' to "t", 'ط' to "t", 'ث' to "s", 'س' to "s", 'ص' to "s",
        'ج' to "j", 'چ' to "c", 'ح' to "h", 'ہ' to "h", 'خ' to "k", 'ک' to "k", 'ق' to "k", 'د' to "d", 'ڈ' to "d", 'ذ' to "z", 'ز' to "z",
        'ض' to "z", 'ظ' to "z", 'ژ' to "z", 'ر' to "r", 'ڑ' to "r", 'ش' to "s", 'غ' to "g", 'گ' to "g", 'ف' to "f", 'ل' to "l", 'م' to "m", 'ن' to "n")

    /** Sirf consonants: لاہور aur "lahore" dono "lhr". Chhote skeleton bekaar hain, is liye "" . */
    fun skeleton(word: String): String {
        val b = StringBuilder()
        if (word.any { it in '\u0600'..'\u06FF' }) {
            for (c in word) urduLetters[c]?.let { b.append(it) }
        } else {
            val w = word.replace("ph", "f").replace("ch", "c").replace("sh", "s").replace("kh", "k").replace("gh", "g")
                .replace("th", "t").replace("dh", "d").replace("bh", "b").replace("q", "k").replace("x", "ks")
            for (c in w) if (c in 'a'..'z' && c !in "aeiouyw") b.append(c)
        }
        val out = b.toString().replace(Regex("(.)\\1+"), "$1")
        return if (out.length >= 3) out else ""
    }

    /** Matlab wale terms (stopwords ke baghair). */
    fun words(s: String): List<String> = norm(s).split(' ').filter { it.length >= 2 && (it !in stop || it in concept && it == "کل") }.map { w ->
        concept[w] ?: if (w.length > 3 && w.all { it in 'a'..'z' } && w.endsWith("s") && !w.endsWith("ss")) concept[w.dropLast(1)] ?: w.dropLast(1) else w
    }.distinct()

    /** Index ke liye: words + "~skeleton". */
    fun terms(s: String): Set<String> {
        val out = LinkedHashSet<String>()
        out.addAll(words(s))
        for (w in norm(s).split(' ')) if (w.length >= 3 && w !in stop && w !in concept) skeleton(w).let { if (it.isNotEmpty()) out.add("~$it") }
        return out
    }

    private fun negated(w: List<String>) = "not" in w || "dislike" in w

    private val slotPatterns = listOf(
        Regex("(?:my|mera|meri|mere|میرا|میری|میرے) (.{2,30}?) (?:is|ہے) (.{1,40})"),
        Regex("(?:my|mera|meri|mere|میرا|میری|میرے) (.{2,30}?) (\\S+) (?:hai|h|ہے)$")
    )

    private fun slot(s: String): Pair<Set<String>, Set<String>>? {
        val n = norm(s)
        for (p in slotPatterns) p.find(n)?.let { m ->
            val k = words(m.groupValues[1]).toSet()
            val v = words(m.groupValues[2]).toSet()
            if (k.isNotEmpty() && v.isNotEmpty()) return k to v
        }
        Regex("(?:i live in|main) (\\S+)(?: (?:mein|me) (?:rehta|rehti|rahta|rahti))").find(n)?.let { return setOf("live") to setOf(it.groupValues[1]) }
        Regex("i live in (\\S+)").find(n)?.let { return setOf("live") to setOf(it.groupValues[1]) }
        return null
    }

    /** Mohtaat: sirf saaf takraao. Faisla hamesha user karta hai. */
    fun contradicts(a: String, b: String): Boolean {
        val x = slot(a); val y = slot(b)
        if (x != null && y != null && x.first == y.first && x.second.intersect(y.second).isEmpty()) return true
        val wa = words(a); val wb = words(b)
        if (negated(wa) == negated(wb)) return false
        val drop = setOf("like", "not", "dislike")
        val ca = wa.filter { it !in drop }.toSet(); val cb = wb.filter { it !in drop }.toSet()
        return ca.isNotEmpty() && ca == cb
    }

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /** Matn mein likhi tareekh; 0 = koi saaf tareekh nahi. ("kal" mubham hai, chhor diya.) */
    fun eventTime(s: String, now: Long): Long {
        fun at(y: Int, m: Int, d: Int): Long = if (m !in 1..12 || d !in 1..31) 0L else
            Calendar.getInstance().apply { clear(); set(y, m - 1, d, 12, 0) }.timeInMillis
        val t = s.lowercase()
        Regex("\\b(20\\d\\d)-(\\d{1,2})-(\\d{1,2})\\b").find(t)?.let { return at(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt()) }
        val year = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)
        Regex("\\b(\\d{1,2})(?:st|nd|rd|th)? (jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*(?:,? (20\\d\\d))?\\b").find(t)?.let {
            return at(it.groupValues[3].toIntOrNull() ?: year, months.indexOf(it.groupValues[2]) + 1, it.groupValues[1].toInt())
        }
        val w = words(s)
        return when { "tomorrow" in w && "kal" !in norm(s).split(' ') && "کل" !in s -> now + 86_400_000L; "today" in w -> now; else -> 0L }
    }

    private val relation = Regex("(?i)(?:brother|sister|friend|bhai|behan|behen|dost|wife|husband|boss|teacher|بھائی|بہن|دوست)(?: (?:ka naam|is|named|کا نام))? (\\p{Lu}[\\p{Ll}]{2,}|[\\u0600-\\u06FF]{3,})")

    fun entities(s: String, known: List<String> = emptyList()): List<String> {
        val out = LinkedHashSet<String>()
        for (k in known) if (k.length >= 3 && s.contains(k, true)) out.add(k)
        relation.findAll(s).forEach { val v = it.groupValues[1]; if (norm(v) !in stop) out.add(v) }
        return out.take(8)
    }
}
