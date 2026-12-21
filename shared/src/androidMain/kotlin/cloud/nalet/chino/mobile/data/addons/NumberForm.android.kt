package cloud.nalet.chino.mobile.data.addons

import java.text.NumberFormat
import java.util.Locale

private fun localeOf(languageTag: String): Locale =
    if (languageTag.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(languageTag)

internal actual fun formatDecimal(value: Double, decimals: Int, languageTag: String): String =
    NumberFormat.getNumberInstance(localeOf(languageTag)).apply {
        minimumFractionDigits = decimals
        maximumFractionDigits = decimals
    }.format(value)

internal actual fun formatPercent(percent: Int, languageTag: String): String =
    NumberFormat.getPercentInstance(localeOf(languageTag)).format(percent / 100.0)
