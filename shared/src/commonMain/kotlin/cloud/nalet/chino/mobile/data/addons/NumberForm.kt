package cloud.nalet.chino.mobile.data.addons

import cloud.nalet.chino.mobile.preferredLanguageTags

/*
 * The numbers an app writes around a contribution, in the person's language
 * (19.9): their digits, their separators and the percent's form are the
 * platform's own formatter's. The app rounds; the platform only writes.
 */

/** The number form of the language [languageTag] (BCP 47, "de-CH"); of the
 *  platform's own default for "". */
data class NumberForm(val languageTag: String) {
    /** A whole number, its thousands set apart: "9,999", in German "9.999". */
    fun whole(n: Long): String = formatDecimal(n.toDouble(), 0, languageTag)

    /** [tenths] tenths with their one digit after the point: 14 is "1.4",
     *  in German "1,4". */
    fun tenths(tenths: Long): String = formatDecimal(tenths / 10.0, 1, languageTag)

    /** A whole percent: "62%", in German "62 %". */
    fun percent(percent: Int): String = formatPercent(percent, languageTag)

    /** The byte's symbol, as in "512 B" and "2.2 GB": French counts in
     *  octets ("o", "Go"). */
    val byteSymbol: String get() = if (languageTag.substringBefore('-').substringBefore('_').lowercase() == "fr") "o" else "B"
}

/** The number form of the phone's language, the first it prefers. */
fun phoneNumbers(): NumberForm = NumberForm(preferredLanguageTags().firstOrNull().orEmpty())

/** [value] with exactly [decimals] digits after the point, by the platform. */
internal expect fun formatDecimal(value: Double, decimals: Int, languageTag: String): String

/** [percent] in the hundred as a percentage, by the platform. */
internal expect fun formatPercent(percent: Int, languageTag: String): String
