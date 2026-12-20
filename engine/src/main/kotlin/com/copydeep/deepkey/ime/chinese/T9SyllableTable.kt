package com.copydeep.deepkey.ime.chinese

/**
 * Static Mandarin T9 key mapping and valid pinyin syllable table derived from
 * `tools/rime/source/rime-ice.zip` (`cn_dicts/`).
 *
 * Pure Kotlin (no Android imports) so T9 syllable filtering and buffer logic
 * run in fast JVM unit tests.
 */
object T9SyllableTable {

    const val MAX_SYLLABLE_LENGTH = 6

    private val LETTER_TO_DIGIT = charArrayOf(
        '2', '2', '2',      // a b c
        '3', '3', '3',      // d e f
        '4', '4', '4',      // g h i
        '5', '5', '5',      // j k l
        '6', '6', '6',      // m n o
        '7', '7', '7', '7', // p q r s
        '8', '8', '8',      // t u v
        '9', '9', '9', '9', // w x y z
    )

    private val DIGIT_TO_LETTERS = arrayOf(
        "abc",  // 2
        "def",  // 3
        "ghi",  // 4
        "jkl",  // 5
        "mno",  // 6
        "pqrs", // 7
        "tuv",  // 8
        "wxyz", // 9
    )

    /**
     * All 418 standard Mandarin pinyin syllables present in `rime-ice`
     * dictionaries (plus `lue`/`nue` aliases derived in `t9.custom.yaml`),
     * sorted alphabetically.
     */
    val SYLLABLES: List<String> = listOf(
        "a", "ai", "an", "ang", "ao",
        "ba", "bai", "ban", "bang", "bao", "bei", "ben", "beng", "bi", "bian", "biang", "biao", "bie", "bin", "bing", "bo", "bu",
        "ca", "cai", "can", "cang", "cao", "ce", "cei", "cen", "ceng", "cha", "chai", "chan", "chang", "chao", "che", "chen", "cheng", "chi", "chong", "chou", "chu", "chua", "chuai", "chuan", "chuang", "chui", "chun", "chuo", "ci", "cong", "cou", "cu", "cuan", "cui", "cun", "cuo",
        "da", "dai", "dan", "dang", "dao", "de", "dei", "den", "deng", "di", "dia", "dian", "diao", "die", "ding", "diu", "dong", "dou", "du", "duan", "dui", "dun", "duo",
        "e", "ei", "en", "eng", "er",
        "fa", "fan", "fang", "fei", "fen", "feng", "fiao", "fo", "fou", "fu",
        "ga", "gai", "gan", "gang", "gao", "ge", "gei", "gen", "geng", "gong", "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun", "guo",
        "ha", "hai", "han", "hang", "hao", "he", "hei", "hen", "heng", "hong", "hou", "hu", "hua", "huai", "huan", "huang", "hui", "hun", "huo",
        "ji", "jia", "jian", "jiang", "jiao", "jie", "jin", "jing", "jiong", "jiu", "ju", "juan", "jue", "jun",
        "ka", "kai", "kan", "kang", "kao", "ke", "kei", "ken", "keng", "kong", "kou", "ku", "kua", "kuai", "kuan", "kuang", "kui", "kun", "kuo",
        "la", "lai", "lan", "lang", "lao", "le", "lei", "leng", "li", "lia", "lian", "liang", "liao", "lie", "lin", "ling", "liu", "lo", "long", "lou", "lu", "luan", "lue", "lun", "luo", "lv", "lve",
        "ma", "mai", "man", "mang", "mao", "me", "mei", "men", "meng", "mi", "mian", "miao", "mie", "min", "ming", "miu", "mo", "mou", "mu",
        "na", "nai", "nan", "nang", "nao", "ne", "nei", "nen", "neng", "ni", "nia", "nian", "niang", "niao", "nie", "nin", "ning", "niu", "nong", "nou", "nu", "nuan", "nue", "nun", "nuo", "nv", "nve",
        "o", "ou",
        "pa", "pai", "pan", "pang", "pao", "pei", "pen", "peng", "pi", "pian", "piao", "pie", "pin", "ping", "po", "pou", "pu",
        "qi", "qia", "qian", "qiang", "qiao", "qie", "qin", "qing", "qiong", "qiu", "qu", "quan", "que", "qun",
        "ran", "rang", "rao", "re", "ren", "reng", "ri", "rong", "rou", "ru", "rua", "ruan", "rui", "run", "ruo",
        "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha", "shai", "shan", "shang", "shao", "she", "shei", "shen", "sheng", "shi", "shou", "shu", "shua", "shuai", "shuan", "shuang", "shui", "shun", "shuo", "si", "song", "sou", "su", "suan", "sui", "sun", "suo",
        "ta", "tai", "tan", "tang", "tao", "te", "tei", "teng", "ti", "tian", "tiao", "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun", "tuo",
        "wa", "wai", "wan", "wang", "wei", "wen", "weng", "wo", "wu",
        "xi", "xia", "xian", "xiang", "xiao", "xie", "xin", "xing", "xiong", "xiu", "xu", "xuan", "xue", "xun",
        "ya", "yan", "yang", "yao", "ye", "yi", "yin", "ying", "yo", "yong", "you", "yu", "yuan", "yue", "yun",
        "za", "zai", "zan", "zang", "zao", "ze", "zei", "zen", "zeng", "zha", "zhai", "zhan", "zhang", "zhao", "zhe", "zhei", "zhen", "zheng", "zhi", "zhong", "zhou", "zhu", "zhua", "zhuai", "zhuan", "zhuang", "zhui", "zhun", "zhuo", "zi", "zong", "zou", "zu", "zuan", "zui", "zun", "zuo",
    )

    private val SYLLABLE_SET: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        SYLLABLES.toHashSet()
    }

    /** Two-letter consonant initials supported by Rime's `abbrev/^([zcs]h).+$/$1/`. */
    private val TWO_CHAR_INITIALS = listOf("ch", "sh", "zh")

    /** Every letter that can start a Mandarin syllable (23 letters: all except i, u, v). */
    private val ONE_CHAR_OPTIONS: List<String> =
        SYLLABLES.map { it[0].toString() }.distinct().sorted()

    /**
     * Pre-bucketed table indexed by `[length][firstDigit - '2']` (lengths 1..6).
     * Within each bucket: full syllables sorted alphabetically, followed by
     * two-letter initials (`ch`/`sh`/`zh`) for length 2.
     */
    private val BUCKETS: Array<Array<List<String>>> = Array(MAX_SYLLABLE_LENGTH + 1) { len ->
        Array(8) { digitIndex ->
            val digit = ('2'.code + digitIndex).toChar()
            when (len) {
                0 -> emptyList()
                1 -> ONE_CHAR_OPTIONS.filter { digitFor(it[0]) == digit }
                2 -> {
                    val full = SYLLABLES.filter { it.length == 2 && digitFor(it[0]) == digit }
                    val initials = TWO_CHAR_INITIALS.filter { digitFor(it[0]) == digit }
                    full + initials
                }
                else -> SYLLABLES.filter { it.length == len && digitFor(it[0]) == digit }
            }
        }
    }

    /** Maps an ASCII letter (`a`–`z`, case-insensitive) to its T9 digit (`2`–`9`), or null. */
    fun digitFor(letter: Char): Char? {
        val lower = letter.lowercaseChar()
        if (lower !in 'a'..'z') return null
        return LETTER_TO_DIGIT[lower - 'a']
    }

    /** Returns the lowercase letters assigned to T9 digit [digit] (`2`–`9`), or empty string. */
    fun lettersFor(digit: Char): String {
        if (digit !in '2'..'9') return ""
        return DIGIT_TO_LETTERS[digit - '2']
    }

    /** True for characters accepted in a T9 input buffer: digits `2`–`9`, `a`–`z`, or `'`. */
    fun isT9InputChar(ch: Char): Boolean =
        ch in '2'..'9' || ch in 'a'..'z' || ch == '\''

    fun isValidSyllable(syllable: String): Boolean = syllable in SYLLABLE_SET

    /**
     * Enumerates all legal first-syllable pinyin options matching prefixes of
     * [input] before the first syllable delimiter `'`, ordered by descending
     * length then alphabetical order (matching iOS 18's T9 pinyin bar, e.g.
     * `"64426"` -> `["mi", "ni", "m", "n", "o"]`).
     *
     * Supports mixed digits (`2`–`9`) and exact flicked/long-pressed letters (`a`–`z`).
     */
    fun firstSyllableOptions(input: String): List<String> {
        val start = input.indexOfFirst { it != '\'' }
        if (start < 0) return emptyList()
        val end = input.indexOf('\'', start).let { if (it < 0) input.length else it }
        val segLen = end - start
        if (segLen <= 0) return emptyList()

        val firstChar = input[start].lowercaseChar()
        val firstDigit = when (firstChar) {
            in '2'..'9' -> firstChar
            in 'a'..'z' -> digitFor(firstChar) ?: return emptyList()
            else -> return emptyList()
        }
        val digitIndex = firstDigit - '2'
        val maxLen = segLen.coerceAtMost(MAX_SYLLABLE_LENGTH)
        val result = ArrayList<String>(12)

        for (len in maxLen downTo 1) {
            val bucket = BUCKETS[len][digitIndex]
            for (candidate in bucket) {
                if (matchesSegment(candidate, input, start, len)) {
                    result.add(candidate)
                }
            }
        }
        return result
    }

    private fun matchesSegment(candidate: String, input: String, start: Int, len: Int): Boolean {
        for (i in 0 until len) {
            val token = input[start + i].lowercaseChar()
            val letter = candidate[i]
            val ok = when (token) {
                in '2'..'9' -> LETTER_TO_DIGIT[letter - 'a'] == token
                in 'a'..'z' -> letter == token
                else -> false
            }
            if (!ok) return false
        }
        return true
    }
}
