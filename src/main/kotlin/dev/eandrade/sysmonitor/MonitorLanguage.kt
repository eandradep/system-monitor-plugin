package dev.eandrade.sysmonitor

import com.intellij.DynamicBundle
import java.util.Locale

internal fun tr(en: String, es: String): String = translated(DynamicBundle.getLocale(), en, es)

internal fun translated(locale: Locale, en: String, es: String) = if (locale.language == "es") es else en
