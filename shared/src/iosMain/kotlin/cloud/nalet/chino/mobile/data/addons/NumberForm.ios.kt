package cloud.nalet.chino.mobile.data.addons

import platform.Foundation.NSLocale
import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterDecimalStyle
import platform.Foundation.NSNumberFormatterPercentStyle
import platform.Foundation.currentLocale
import platform.Foundation.numberWithDouble

private fun formatter(languageTag: String): NSNumberFormatter = NSNumberFormatter().apply {
    locale = if (languageTag.isEmpty()) NSLocale.currentLocale else NSLocale(localeIdentifier = languageTag)
}

internal actual fun formatDecimal(value: Double, decimals: Int, languageTag: String): String =
    formatter(languageTag).apply {
        numberStyle = NSNumberFormatterDecimalStyle
        minimumFractionDigits = decimals.toULong()
        maximumFractionDigits = decimals.toULong()
    }.stringFromNumber(NSNumber.numberWithDouble(value)).orEmpty()

internal actual fun formatPercent(percent: Int, languageTag: String): String =
    formatter(languageTag).apply {
        numberStyle = NSNumberFormatterPercentStyle
        maximumFractionDigits = 0u
    }.stringFromNumber(NSNumber.numberWithDouble(percent / 100.0)).orEmpty()
