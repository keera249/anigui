package com.anigui.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.anigui.app.MainActivity
import com.anigui.app.R
import com.anigui.app.data.AppTheme
import com.anigui.app.data.NextEpisodeCountdownFormatter
import com.anigui.app.data.nowUnix
import kotlin.math.roundToInt
import kotlin.math.sqrt

class SmartHighlightWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            WidgetConstants.ACTION_WIDGET_SHUFFLE -> {
                val snapshot = WidgetSnapshotManager.shuffleSmartHighlight(context)
                val mgr = AppWidgetManager.getInstance(context) ?: return
                val ids = runCatching {
                    mgr.getAppWidgetIds(ComponentName(context, SmartHighlightWidgetProvider::class.java))
                }.getOrNull() ?: IntArray(0)
                if (ids.isNotEmpty()) {
                    updateAllWidgets(context, mgr, ids, snapshot)
                }
            }
            WidgetConstants.ACTION_REFRESH_WIDGET -> {
                val snapshot = WidgetSnapshotManager.rebuildSnapshotFromStore(context)
                WidgetSnapshotManager.ensurePostersCachedAsync(context, snapshot)
                val mgr = AppWidgetManager.getInstance(context) ?: return
                val ids = runCatching {
                    mgr.getAppWidgetIds(ComponentName(context, SmartHighlightWidgetProvider::class.java))
                }.getOrNull() ?: IntArray(0)
                if (ids.isNotEmpty()) {
                    updateAllWidgets(context, mgr, ids, snapshot)
                }
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val snapshot = WidgetSnapshotManager.loadSnapshot(context)
        WidgetSnapshotManager.ensurePostersCachedAsync(context, snapshot)
        updateAllWidgets(context, appWidgetManager, appWidgetIds, snapshot)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        val snapshot = WidgetSnapshotManager.loadSnapshot(context)
        updateSingleWidget(context, appWidgetManager, appWidgetId, newOptions, snapshot)
    }

    internal fun updateAllWidgets(
        context: Context,
        mgr: AppWidgetManager,
        ids: IntArray,
        snapshot: WidgetSnapshot
    ) {
        for (id in ids) {
            val options = runCatching { mgr.getAppWidgetOptions(id) }.getOrNull() ?: Bundle.EMPTY
            updateSingleWidget(context, mgr, id, options, snapshot)
        }
    }

    private fun updateSingleWidget(
        context: Context,
        mgr: AppWidgetManager,
        appWidgetId: Int,
        options: Bundle,
        snapshot: WidgetSnapshot
    ) {
        val theme = AppTheme.fromId(snapshot.themeId)
        val palette = WidgetThemePalette.fromTheme(theme)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            if (!sizes.isNullOrEmpty()) {
                val bitmapScale = if (sizes.size > 1) {
                    (1f / sqrt(sizes.size.toFloat())).coerceIn(0.65f, 0.90f)
                } else {
                    1.0f
                }
                val map = LinkedHashMap<SizeF, RemoteViews>()
                for (sz in sizes) {
                    map[sz] = buildRemoteViews(context, snapshot, palette, bitmapScale)
                }
                runCatching { mgr.updateAppWidget(appWidgetId, RemoteViews(map)) }
                    .onFailure {
                        mgr.updateAppWidget(appWidgetId, buildRemoteViews(context, snapshot, palette, 1.0f))
                    }
                return
            }
        }
        mgr.updateAppWidget(appWidgetId, buildRemoteViews(context, snapshot, palette, 1.0f))
    }

    private fun buildRemoteViews(
        context: Context,
        snapshot: WidgetSnapshot,
        palette: WidgetThemePalette,
        bitmapScale: Float
    ): RemoteViews {
        val isArabic = snapshot.isArabic
        val rv = RemoteViews(context.packageName, R.layout.widget_smart_highlight_2x1)
        rv.setImageViewResource(R.id.widget_bg_fill, palette.surfaceDrawableRes)
        rv.setInt(R.id.widget_shuffle_bg, "setColorFilter", palette.bgElevated)
        rv.setInt(R.id.widget_shuffle_icon, "setColorFilter", palette.accentHover)

        val shuffleIntent = Intent(context, SmartHighlightWidgetProvider::class.java).apply {
            action = WidgetConstants.ACTION_WIDGET_SHUFFLE
        }
        val shufflePi = PendingIntent.getBroadcast(
            context,
            951,
            shuffleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        rv.setOnClickPendingIntent(R.id.widget_shuffle_btn, shufflePi)

        val now = nowUnix()
        val item = if (snapshot.signedIn) snapshot.activeSmartHighlight(now) else null
        if (item == null) {
            rv.setViewVisibility(R.id.widget_hl_poster_wrap, View.GONE)
            rv.setTextColor(R.id.widget_hl_badge, palette.accentHover)
            rv.setTextColor(R.id.widget_hl_title, palette.textPrimary)
            rv.setTextColor(R.id.widget_hl_sub, palette.textSecondary)
            rv.setTextViewText(R.id.widget_hl_badge, if (isArabic) "E-MA" else "E-MA")
            rv.setTextViewText(
                R.id.widget_hl_title,
                if (!snapshot.signedIn) {
                    if (isArabic) "سجّل الدخول أولاً" else "Sign in first"
                } else {
                    if (isArabic) "لا توجد حلقات قادمة" else "No upcoming episodes"
                }
            )
            rv.setTextViewText(
                R.id.widget_hl_sub,
                if (!snapshot.signedIn) {
                    if (isArabic) "افتح التطبيق للمزامنة" else "Open app to sync"
                } else {
                    if (isArabic) "أضف أعمالاً إلى سأشاهده" else "Add titles to Plan to Watch"
                }
            )
            rv.setOnClickPendingIntent(R.id.widget_hl_root, buildOpenHomePendingIntent(context))
            return rv
        }

        rv.setViewVisibility(R.id.widget_hl_poster_wrap, View.VISIBLE)
        val pw = (200 * bitmapScale).roundToInt().coerceAtLeast(110)
        val ph = (pw * 1.5f).roundToInt().coerceAtLeast(165)
        val bmp = WidgetSnapshotManager.loadCenterCropPosterBitmap(
            context = context,
            anilistId = item.anilistId,
            coverUrl = item.coverUrl,
            title = item.title,
            palette = palette,
            targetW = pw,
            targetH = ph
        )
        rv.setImageViewBitmap(R.id.widget_hl_poster, bmp)
        rv.setImageViewResource(R.id.widget_hl_poster_border, palette.posterBorderDrawableRes)

        val nextInfo = item.toNextEpisodeInfo()
        val countdown = nextInfo?.let { NextEpisodeCountdownFormatter.formatBanner(it, now, isArabic) }
        val isAiringCard = item.isAiring && countdown != null && !snapshot.preferPtwShuffle

        val badgeText = if (isAiringCard) {
            if (isArabic) "أقرب حلقة" else "Next Episode"
        } else {
            if (isArabic) "اقتراح عشوائي" else "Random Pick"
        }
        val subText = if (isAiringCard) {
            countdown!!
        } else {
            val base = if (isArabic) "من قائمة سأشاهده" else "From Plan to Watch"
            item.seasonYear?.let { "$base • $it" } ?: base
        }

        rv.setTextColor(R.id.widget_hl_badge, palette.accentHover)
        rv.setTextColor(R.id.widget_hl_title, palette.textPrimary)
        rv.setTextColor(R.id.widget_hl_sub, palette.textSecondary)
        rv.setTextViewText(R.id.widget_hl_badge, badgeText)
        rv.setTextViewText(R.id.widget_hl_title, item.title)
        rv.setTextViewText(R.id.widget_hl_sub, subText)

        val openPi = buildOpenDetailsPendingIntent(context, item)
        rv.setOnClickPendingIntent(R.id.widget_hl_root, openPi)
        rv.setOnClickPendingIntent(R.id.widget_hl_poster_wrap, openPi)
        rv.setOnClickPendingIntent(R.id.widget_hl_text_wrap, openPi)
        return rv
    }

    private fun buildOpenDetailsPendingIntent(context: Context, item: WidgetHighlightItem): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = WidgetConstants.ACTION_WIDGET_OPEN_DETAILS
            data = Uri.parse("anigui://widget/details/${Uri.encode(item.anilistId)}")
            putExtra(WidgetConstants.EXTRA_ANILIST_ID, item.anilistId)
            putExtra(WidgetConstants.EXTRA_ANIME_ID, item.animeId)
            putExtra(WidgetConstants.EXTRA_TITLE, item.title)
            putExtra(WidgetConstants.EXTRA_MEDIA_KIND, item.mediaKind.wire)
            putExtra(WidgetConstants.EXTRA_COVER_URL, item.coverUrl.orEmpty())
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            950,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildOpenHomePendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = WidgetConstants.ACTION_WIDGET_OPEN_HOME
            data = Uri.parse("anigui://widget/home")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            952,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
