package vn.ndang.aovcollector

/**
 * Hero names pasted as plain text for a run of chosen heroes ([BuiltInMacros.named]): a list copied from patch notes
 * or typed, one name a line or several on one line ("Violet, Murad và Nakroth"), with bullets, numbers and notes
 * around them ("1. Lữ Bố (tăng sức mạnh)", "- Violet: giảm sát thương chiêu 2", "Tăng sức mạnh: Điêu Thuyền").
 * A line that ends with ":" is a heading and is left out. Of the parts of a line around ":" or " - ", the name kept
 * from earlier runs ([known]) is taken, else the part written as a name, each word capitalised, else a short part.
 * Names the same but for a letter ([HeroFinder.same]) are taken once, in the spelling kept from earlier runs.
 */
object HeroList {
    private val ITEMS = Regex("[\\n\\r,;|•·、\\t]+|\\s+(?:và|and|&)\\s+", RegexOption.IGNORE_CASE)
    private val PARTS = Regex("\\s*[:：]\\s*|\\s+[-–—]\\s+")
    private val LEAD = Regex("^[\\s\\-–—*+>#.)\\]\\d]+")
    private val NOTES = Regex("\\([^)]*\\)|\\[[^]]*]")
    private val SPACES = Regex("\\s+")

    /** A hero's name: at most this long ([BuiltInMacros.named]) and of so many words; a part written small, of fewer. */
    const val MAX_LENGTH = 40
    private const val MAX_WORDS = 4
    private const val SMALL_WORDS = 2

    fun parse(text: String, known: List<String> = emptyList()): List<String> {
        val kept = known.map { StorageNames.ascii(it) to it }
        val out = ArrayList<String>()
        for (item in text.split(ITEMS)) {
            val clean = NOTES.replace(item, " ").trim()
            if (clean.endsWith(':') || clean.endsWith('：')) continue
            val parts = clean.split(PARTS).map { tidy(it) }.filter { part -> part.count { it.isLetter() } >= 2 }
            val name =
                parts.firstNotNullOfOrNull { part -> kept.firstOrNull { HeroFinder.same(it.first, StorageNames.ascii(part)) }?.second }
                    ?: parts.firstOrNull { titled(it) }
                    ?: parts.firstOrNull { it.split(' ').size <= SMALL_WORDS }
                    ?: continue
            if (name.length > MAX_LENGTH || name.split(' ').size > MAX_WORDS) continue
            if (out.none { HeroFinder.same(StorageNames.ascii(it), StorageNames.ascii(name)) }) out += name
        }
        return out
    }

    private fun tidy(part: String) = LEAD.replace(part, "").replace(SPACES, " ").trim { !it.isLetterOrDigit() && it != '\'' && it != '’' }

    /** Each word starting with a capital, as "Lữ Bố", "Tel'Annas", "Điêu Thuyền". */
    private fun titled(part: String) = part.split(' ').all { word -> word.firstOrNull { it.isLetter() }?.isUpperCase() == true }
}
