package io.github.achierwdd.dailypulse.ui.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object TimeFormatter {
    private val displayFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)

    fun formatUtcIso(isoUtc: String, zoneId: ZoneId = ZoneId.of("Asia/Shanghai")): String {
        if (isoUtc.isBlank()) return ""
        return try {
            val instant = Instant.parse(isoUtc.trim())
            displayFormatter.format(instant.atZone(zoneId))
        } catch (_: Exception) {
            isoUtc
        }
    }
}

object LinkOpener {
    fun openArticleUrl(context: Context, rawUrl: String) {
        val uri = runCatching { Uri.parse(rawUrl.trim()) }.getOrNull()
        val scheme = uri?.scheme?.lowercase(Locale.ROOT)
        if (uri == null || (scheme != "https" && scheme != "http")) {
            Toast.makeText(context, "原文链接无效", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .launchUrl(context, uri)
        } catch (_: ActivityNotFoundException) {
            try {
                val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "未找到可用的浏览器应用", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
