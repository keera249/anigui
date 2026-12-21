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
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class WidgetPreset {
    SINGLE_1X1,
    MEDIUM_2X2,
    CAPSULE_4X1,
    SHOWCASE_4X2
}

open class ContinueWatchingWidgetProvider(
    private val preset: WidgetPreset = WidgetPreset.CAPSULE_4X1
) : AppWidgetProvider() {

    private data class SlotIds(
        val slotId: Int,
        val posterId: Int,
        val progressId: Int,
        val borderId: Int
    )

    private data class WidgetLayoutSpec(
        val layoutRes: Int,
        val totalSlotsInLayout: Int,
        val activeSlotCount: Int,
        val hasHeader: Boolean,
        val hasBgFill: Boolean,
        val isCapsuleBg: Boolean,
        val is1x1: Boolean,
        val posterW: Int,
        val posterH: Int
    )

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == WidgetConstants.ACTION_REFRESH_WIDGET) {
            val snapshot = WidgetSnapshotManager.rebuildSnapshotFromStore(context)
            WidgetSnapshotManager.ensurePostersCachedAsync(context, snapshot)
            val mgr = AppWidgetManager.getInstance(context) ?: return
            val providers = listOf(
                ContinueWatchingSingleWidgetProvider::class.java to ContinueWatchingSingleWidgetProvider(),
                ContinueWatchingMediumWidgetProvider::class.java to ContinueWatchingMediumWidgetProvider(),
                ContinueWatchingWidgetProvider::class.java to ContinueWatchingWidgetProvider(),
                ContinueWatchingLargeWidgetProvider::class.java to ContinueWatchingLargeWidgetProvider()
            )
            for ((cls, instance) in providers) {
                val ids = runCatching {
                    mgr.getAppWidgetIds(ComponentName(context, cls))
                }.getOrNull() ?: IntArray(0)
                if (ids.isNotEmpty()) {
                    instance.updateAllWidgets(context, mgr, ids, snapshot)
                }
            }
            val smartIds = runCatching {
                mgr.getAppWidgetIds(ComponentName(context, SmartHighlightWidgetProvider::class.java))
            }.getOrNull() ?: IntArray(0)
            if (smartIds.isNotEmpty()) {
                SmartHighlightWidgetProvider().updateAllWidgets(context, mgr, smartIds, snapshot)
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
                    (1f / sqrt(sizes.size.toFloat())).coerceIn(0.62f, 0.90f)
                } else {
                    1.0f
                }
                val map = LinkedHashMap<SizeF, RemoteViews>()
                for (sz in sizes) {
                    val spec = specForSizeDp(sz.width, sz.height)
                    map[sz] = buildRemoteViews(context, snapshot, palette, spec, bitmapScale)
                }
                runCatching { mgr.updateAppWidget(appWidgetId, RemoteViews(map)) }
                    .onFailure {
                        val fallbackSpec = specForOptions(options)
                        mgr.updateAppWidget(
                            appWidgetId,
                            buildRemoteViews(context, snapshot, palette, fallbackSpec, 1.0f)
                        )
                    }
                return
            }
        }

        val spec = specForOptions(options)
        val rv = buildRemoteViews(context, snapshot, palette, spec, 1.0f)
        mgr.updateAppWidget(appWidgetId, rv)
    }

    private fun defaultSizeForPreset(): Pair<Float, Float> = when (preset) {
        WidgetPreset.SINGLE_1X1 -> 90f to 90f
        WidgetPreset.MEDIUM_2X2 -> 170f to 170f
        WidgetPreset.CAPSULE_4X1 -> 300f to 72f
        WidgetPreset.SHOWCASE_4X2 -> 320f to 190f
    }

    private fun specForOptions(options: Bundle): WidgetLayoutSpec {
        val (defaultW, defaultH) = defaultSizeForPreset()
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)

        val effW = when {
            minW > 0 && maxW > 0 -> (minW + maxW) / 2f
            minW > 0 -> minW.toFloat()
            maxW > 0 -> maxW.toFloat()
            else -> defaultW
        }
        val effH = when {
            minH > 0 && maxH > 0 -> (minH + maxH) / 2f
            minH > 0 -> minH.toFloat()
            maxH > 0 -> maxH.toFloat()
            else -> defaultH
        }
        return specForSizeDp(effW, effH)
    }

    private fun specForSizeDp(widthDp: Float, heightDp: Float): WidgetLayoutSpec = when (preset) {
        WidgetPreset.SINGLE_1X1 -> WidgetLayoutSpec(
            layoutRes = R.layout.widget_cw_1x1,
            totalSlotsInLayout = 1,
            activeSlotCount = 1,
            hasHeader = false,
            hasBgFill = false,
            isCapsuleBg = false,
            is1x1 = true,
            posterW = 340,
            posterH = 510
        )
        WidgetPreset.MEDIUM_2X2 -> {
            if (widthDp < 105f && heightDp < 105f) {
                WidgetLayoutSpec(
                    layoutRes = R.layout.widget_cw_1x1,
                    totalSlotsInLayout = 1,
                    activeSlotCount = 1,
                    hasHeader = false,
                    hasBgFill = false,
                    isCapsuleBg = false,
                    is1x1 = true,
                    posterW = 320,
                    posterH = 480
                )
            } else {
                WidgetLayoutSpec(
                    layoutRes = R.layout.widget_cw_2x2,
                    totalSlotsInLayout = 2,
                    activeSlotCount = 2,
                    hasHeader = false,
                    hasBgFill = true,
                    isCapsuleBg = false,
                    is1x1 = false,
                    posterW = 250,
                    posterH = 375
                )
            }
        }
        WidgetPreset.CAPSULE_4X1 -> {
            val active = when {
                widthDp < 110f -> 1
                widthDp < 175f -> 2
                widthDp < 245f -> 3
                else -> 4
            }
            WidgetLayoutSpec(
                layoutRes = R.layout.widget_cw_4x1,
                totalSlotsInLayout = 4,
                activeSlotCount = active,
                hasHeader = false,
                hasBgFill = true,
                isCapsuleBg = true,
                is1x1 = false,
                posterW = 170,
                posterH = 255
            )
        }
        WidgetPreset.SHOWCASE_4X2 -> {
            val active = when {
                widthDp < 130f -> 1
                widthDp < 210f -> 2
                widthDp >= 400f -> 4
                else -> 3
            }
            val w = if (active >= 4) 180 else 220
            val h = if (active >= 4) 270 else 330
            WidgetLayoutSpec(
                layoutRes = R.layout.widget_cw_4x2,
                totalSlotsInLayout = 4,
                activeSlotCount = active,
                hasHeader = true,
                hasBgFill = true,
                isCapsuleBg = false,
                is1x1 = false,
                posterW = w,
                posterH = h
            )
        }
    }

    private fun buildRemoteViews(
        context: Context,
        snapshot: WidgetSnapshot,
        palette: WidgetThemePalette,
        spec: WidgetLayoutSpec,
        bitmapScale: Float
    ): RemoteViews {
        val isArabic = snapshot.isArabic
        if (!snapshot.signedIn || snapshot.items.isEmpty()) {
            return buildEmptyRemoteViews(context, palette, isArabic, spec.is1x1)
        }
        return buildPosterGridRemoteViews(
            context = context,
            spec = spec,
            items = snapshot.items.take(spec.activeSlotCount),
            palette = palette,
            isArabic = isArabic,
            bitmapScale = bitmapScale
        )
    }

    private fun applyChromeColors(
        context: Context,
        rv: RemoteViews,
        palette: WidgetThemePalette,
        hasBgFill: Boolean,
        isCapsuleBg: Boolean,
        hasHeader: Boolean,
        isArabic: Boolean
    ) {
        if (hasBgFill) {
            rv.setImageViewResource(
                R.id.widget_bg_fill,
                if (isCapsuleBg) palette.capsuleDrawableRes else palette.surfaceDrawableRes
            )
        }
        if (hasHeader) {
            rv.setInt(R.id.widget_header_dot, "setColorFilter", palette.accentHover)
            rv.setInt(R.id.widget_header_accent_line, "setColorFilter", palette.accent)
            rv.setTextColor(R.id.widget_header_brand, palette.accentHover)
            rv.setTextColor(R.id.widget_header_title, palette.textPrimary)
            rv.setTextViewText(
                R.id.widget_header_title,
                if (isArabic) "أكمل المشاهدة" else "Continue Watching"
            )
            rv.setOnClickPendingIntent(R.id.widget_header_bar, buildOpenHomePendingIntent(context))
        }
    }

    private fun bindRefreshButton(context: Context, rv: RemoteViews, palette: WidgetThemePalette) {
        rv.setInt(R.id.widget_refresh_bg, "setColorFilter", palette.bgElevated)
        rv.setInt(R.id.widget_refresh_icon, "setColorFilter", palette.textSecondary)
        val refreshIntent = Intent(context, ContinueWatchingWidgetProvider::class.java).apply {
            action = WidgetConstants.ACTION_REFRESH_WIDGET
        }
        val pi = PendingIntent.getBroadcast(
            context,
            901,
            refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        rv.setOnClickPendingIntent(R.id.widget_refresh_btn, pi)
    }

    private fun buildResumePendingIntent(
        context: Context,
        item: WidgetCwItem,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = WidgetConstants.ACTION_WIDGET_RESUME
            data = Uri.parse("anigui://widget/resume/${Uri.encode(item.anilistId)}/${Uri.encode(item.epNo)}")
            putExtra(WidgetConstants.EXTRA_ANILIST_ID, item.anilistId)
            putExtra(WidgetConstants.EXTRA_ANIME_ID, item.animeId)
            putExtra(WidgetConstants.EXTRA_EP_NO, item.epNo)
            putExtra(WidgetConstants.EXTRA_TITLE, item.title)
            putExtra(WidgetConstants.EXTRA_MEDIA_KIND, item.mediaKind.wire)
            putExtra(WidgetConstants.EXTRA_COVER_URL, item.coverUrl.orEmpty())
            putExtra(WidgetConstants.EXTRA_HAS_RESUME, item.hasResume)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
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
            900,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildEmptyRemoteViews(
        context: Context,
        palette: WidgetThemePalette,
        isArabic: Boolean,
        compact1x1: Boolean
    ): RemoteViews {
        if (compact1x1) {
            val rv = RemoteViews(context.packageName, R.layout.widget_cw_1x1_empty)
            rv.setImageViewResource(R.id.widget_bg_fill, palette.surfaceDrawableRes)
            rv.setImageViewResource(R.id.widget_empty_logo, palette.logoDrawableRes)
            rv.setOnClickPendingIntent(R.id.widget_empty_root, buildOpenHomePendingIntent(context))
            return rv
        }
        val rv = RemoteViews(context.packageName, R.layout.widget_continue_watching_empty)
        applyChromeColors(
            context = context,
            rv = rv,
            palette = palette,
            hasBgFill = true,
            isCapsuleBg = false,
            hasHeader = false,
            isArabic = isArabic
        )
        rv.setImageViewResource(R.id.widget_empty_logo, palette.logoDrawableRes)
        rv.setTextViewText(
            R.id.widget_empty_title,
            if (isArabic) "لا توجد مشاهدات حالياً" else "Nothing watching yet"
        )
        rv.setTextViewText(
            R.id.widget_empty_sub,
            if (isArabic) "اضغط لفتح الرئيسية والاستكشاف" else "Tap to open Home & Discover"
        )
        rv.setTextColor(R.id.widget_empty_title, palette.textPrimary)
        rv.setTextColor(R.id.widget_empty_sub, palette.textSecondary)
        bindRefreshButton(context, rv, palette)
        rv.setOnClickPendingIntent(R.id.widget_empty_root, buildOpenHomePendingIntent(context))
        return rv
    }

    private fun buildPosterGridRemoteViews(
        context: Context,
        spec: WidgetLayoutSpec,
        items: List<WidgetCwItem>,
        palette: WidgetThemePalette,
        isArabic: Boolean,
        bitmapScale: Float
    ): RemoteViews {
        val rv = RemoteViews(context.packageName, spec.layoutRes)
        applyChromeColors(
            context = context,
            rv = rv,
            palette = palette,
            hasBgFill = spec.hasBgFill,
            isCapsuleBg = spec.isCapsuleBg,
            hasHeader = spec.hasHeader,
            isArabic = isArabic
        )

        val allSlots = listOf(
            SlotIds(R.id.widget_slot_1, R.id.widget_poster_1, R.id.widget_progress_1, R.id.widget_poster_border_1),
            SlotIds(R.id.widget_slot_2, R.id.widget_poster_2, R.id.widget_progress_2, R.id.widget_poster_border_2),
            SlotIds(R.id.widget_slot_3, R.id.widget_poster_3, R.id.widget_progress_3, R.id.widget_poster_border_3),
            SlotIds(R.id.widget_slot_4, R.id.widget_poster_4, R.id.widget_progress_4, R.id.widget_poster_border_4)
        )

        val scaledW = (spec.posterW * bitmapScale).roundToInt().coerceAtLeast(110)
        val scaledH = (scaledW * 1.5f).roundToInt().coerceAtLeast(165)

        for (i in 0 until spec.totalSlotsInLayout) {
            val slot = allSlots[i]
            if (i >= spec.activeSlotCount) {
                rv.setViewVisibility(slot.slotId, View.GONE)
                continue
            }
            val item = items.getOrNull(i)
            if (item == null) {
                // Collapse unused slots so present posters expand edge-to-edge without black voids
                rv.setViewVisibility(slot.slotId, View.GONE)
                continue
            }
            rv.setViewVisibility(slot.slotId, View.VISIBLE)
            val posterBmp = WidgetSnapshotManager.loadCenterCropPosterBitmap(
                context = context,
                anilistId = item.anilistId,
                coverUrl = item.coverUrl,
                title = item.title,
                palette = palette,
                targetW = scaledW,
                targetH = scaledH
            )
            rv.setImageViewBitmap(slot.posterId, posterBmp)
            rv.setImageViewResource(slot.borderId, palette.posterBorderDrawableRes)

            val progress = item.progressFraction()
            if (progress > 0.02f) {
                rv.setViewVisibility(slot.progressId, View.VISIBLE)
                rv.setImageViewBitmap(
                    slot.progressId,
                    WidgetSnapshotManager.buildProgressBarBitmap(progress, palette, widthPx = 220, heightPx = 8)
                )
            } else {
                rv.setViewVisibility(slot.progressId, View.GONE)
            }

            val reqBase = when (preset) {
                WidgetPreset.SINGLE_1X1 -> 1100
                WidgetPreset.MEDIUM_2X2 -> 1200
                WidgetPreset.CAPSULE_4X1 -> 1300
                WidgetPreset.SHOWCASE_4X2 -> 1400
            }
            val pi = buildResumePendingIntent(context, item, reqBase + i)
            rv.setOnClickPendingIntent(slot.slotId, pi)
            rv.setOnClickPendingIntent(slot.posterId, pi)
        }
        return rv
    }
}

class ContinueWatchingSingleWidgetProvider : ContinueWatchingWidgetProvider(WidgetPreset.SINGLE_1X1)
class ContinueWatchingMediumWidgetProvider : ContinueWatchingWidgetProvider(WidgetPreset.MEDIUM_2X2)
class ContinueWatchingLargeWidgetProvider : ContinueWatchingWidgetProvider(WidgetPreset.SHOWCASE_4X2)
