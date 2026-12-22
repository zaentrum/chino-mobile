package cloud.nalet.chino.mobile.data.addons

import platform.Foundation.NSLocale
import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterDecimalStyle
import platform.Foundation.NSNumberFormatterPercentStyle
import platform.Foundation.currentLocale
import platform.Foundation.numberWithDouble
import kotlin.native.concurrent.ThreadLocal

/**
 * The formatters made, one for each language and style, kept: a value line is
 * written at every draw, and making a formatter is dear. Every thread has a
 * map of its own, so a formatter is only used by the thread that made it.
 */
@ThreadLocal
private object Formatters {
    private val made = mutableMapOf<String, NSNumberFormatter>()

    fun of(languageTag: String, style: String, set: NSNumberFormatter.() -> Unit): NSNumberFormatter =
        made.getOrPut("$languageTag $style") {
            NSNumberFormatter().apply {
                locale = if (languageTag.isEmpty()) NSLocale.currentLocale else NSLocale(localeIdentifier = languageTag)
                set()
            }
        }
}

internal actual fun formatDecimal(value: Double, decimals: Int, languageTag: String): String =
    Formatters.of(languageTag, "decimal $decimals") {
        numberStyle = NSNumberFormatterDecimalStyle
        minimumFractionDigits = decimals.toULong()
        maximumFractionDigits = decimals.toULong()
    }.stringFromNumber(NSNumber.numberWithDouble(value)).orEmpty()

internal actual fun formatPercent(percent: Int, languageTag: String): String =
    Formatters.of(languageTag, "percent") {
        numberStyle = NSNumberFormatterPercentStyle
        maximumFractionDigits = 0u
    }.stringFromNumber(NSNumber.numberWithDouble(percent / 100.0)).orEmpty()
