package com.example.network

import com.example.data.db.ProxyEntity
import java.util.Locale
import java.util.TimeZone

data class ProxyGeoContext(
  val exitIp: String?,
  val locationAddress: String,
  val countryCode: String?,
  val ianaTimezone: String,
  val utcOffsetSeconds: Int,
  val acceptLanguageHeader: String,
  val jsLocaleTag: String
)

object TimezoneLocaleHelper {

  private val countryToLocale = mapOf(
    "US" to "en-US",
    "GB" to "en-GB",
    "CA" to "en-CA",
    "AU" to "en-AU",
    "NZ" to "en-NZ",
    "IE" to "en-IE",
    "DE" to "de-DE",
    "AT" to "de-AT",
    "CH" to "de-CH",
    "FR" to "fr-FR",
    "BE" to "fr-BE",
    "NL" to "nl-NL",
    "ES" to "es-ES",
    "MX" to "es-MX",
    "AR" to "es-AR",
    "IT" to "it-IT",
    "PT" to "pt-PT",
    "BR" to "pt-BR",
    "PL" to "pl-PL",
    "SE" to "sv-SE",
    "NO" to "nb-NO",
    "DK" to "da-DK",
    "FI" to "fi-FI",
    "TR" to "tr-TR",
    "RU" to "ru-RU",
    "UA" to "uk-UA",
    "JP" to "ja-JP",
    "KR" to "ko-KR",
    "CN" to "zh-CN",
    "TW" to "zh-TW",
    "HK" to "zh-HK",
    "SG" to "en-SG",
    "IN" to "en-IN",
    "PK" to "en-PK",
    "AE" to "ar-AE",
    "SA" to "ar-SA",
    "ID" to "id-ID",
    "TH" to "th-TH",
    "VN" to "vi-VN",
    "PH" to "en-PH",
    "ZA" to "en-ZA"
  )

  fun buildContext(proxy: ProxyEntity?): ProxyGeoContext {
    if (proxy == null) {
      val tz = TimeZone.getDefault()
      val offsetSec = tz.getOffset(System.currentTimeMillis()) / 1000
      val tag = Locale.getDefault().toLanguageTag().ifBlank { "en-US" }
      return ProxyGeoContext(
        exitIp = null,
        locationAddress = "Direct Connection",
        countryCode = null,
        ianaTimezone = tz.id,
        utcOffsetSeconds = offsetSec,
        acceptLanguageHeader = "$tag,en;q=0.9",
        jsLocaleTag = tag
      )
    }

    val tzId = proxy.timezone?.takeIf { it.isNotBlank() } ?: TimeZone.getDefault().id
    val offsetSec = proxy.utcOffsetSeconds ?: run {
      TimeZone.getTimeZone(tzId).getOffset(System.currentTimeMillis()) / 1000
    }
    val cc = proxy.countryCode?.uppercase()?.takeIf { it.isNotBlank() }
    val localeTag = cc?.let { countryToLocale[it] } ?: "en-US"
    val primaryLang = localeTag.substringBefore('-')
    val acceptLang = if (primaryLang == "en") {
      "$localeTag,en;q=0.9"
    } else {
      "$localeTag,$primaryLang;q=0.9,en;q=0.8"
    }

    return ProxyGeoContext(
      exitIp = proxy.exitIp,
      locationAddress = proxy.formattedLocation(),
      countryCode = cc,
      ianaTimezone = tzId,
      utcOffsetSeconds = offsetSec,
      acceptLanguageHeader = acceptLang,
      jsLocaleTag = localeTag
    )
  }

  /**
   * Generates a browser-level JavaScript compatibility shim aligning Date timezone offset,
   * Intl.DateTimeFormat resolvedOptions, and navigator language inside the isolated WebView.
   */
  fun buildWebViewTimezoneShim(context: ProxyGeoContext): String {
    val safeTz = context.ianaTimezone.replace("\\", "\\\\").replace("'", "\\'")
    val safeLocale = context.jsLocaleTag.replace("\\", "\\\\").replace("'", "\\'")
    // JS getTimezoneOffset() returns (UTC - local) in minutes, i.e. negative of utcOffsetSeconds / 60
    val jsOffsetMinutes = -(context.utcOffsetSeconds / 60)

    return """
      (function() {
        try {
          var targetTz = '$safeTz';
          var targetLocale = '$safeLocale';
          var targetOffset = $jsOffsetMinutes;
          if (typeof Date !== 'undefined' && Date.prototype) {
            Date.prototype.getTimezoneOffset = function() { return targetOffset; };
          }
          if (typeof Intl !== 'undefined' && Intl.DateTimeFormat && Intl.DateTimeFormat.prototype) {
            var origResolved = Intl.DateTimeFormat.prototype.resolvedOptions;
            Intl.DateTimeFormat.prototype.resolvedOptions = function() {
              var opts = origResolved.apply(this, arguments);
              opts.timeZone = targetTz;
              if (targetLocale) { opts.locale = targetLocale; }
              return opts;
            };
          }
          if (typeof navigator !== 'undefined' && targetLocale) {
            try {
              Object.defineProperty(navigator, 'language', { get: function() { return targetLocale; }, configurable: true });
              Object.defineProperty(navigator, 'languages', { get: function() { return [targetLocale, 'en-US']; }, configurable: true });
            } catch (_e) {}
          }
        } catch (_err) {}
      })();
    """.trimIndent()
  }

  fun formatUtcOffset(offsetSeconds: Int?): String {
    if (offsetSeconds == null) return ""
    val sign = if (offsetSeconds >= 0) "+" else "-"
    val absSec = kotlin.math.abs(offsetSeconds)
    val hours = absSec / 3600
    val mins = (absSec % 3600) / 60
    return if (mins == 0) "UTC$sign$hours" else String.format(Locale.US, "UTC%s%d:%02d", sign, hours, mins)
  }
}
