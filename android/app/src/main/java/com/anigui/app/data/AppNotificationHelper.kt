package com.anigui.app.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.anigui.app.MainActivity
import com.anigui.app.R
import com.anigui.app.ui.stringsFor
import okhttp3.Request
import java.util.Locale

object AppNotificationHelper {
    const val CHANNEL_NEW_EPISODES = "new_episodes"
    const val CHANNEL_APP_UPDATES = "app_updates"
    const val CHANNEL_SOCIAL = "ema_social_alerts"

    const val GROUP_NEW_EPISODES = "com.anigui.app.NEW_EPISODES"
    const val NOTIF_ID_EPISODES_SUMMARY = 4300
    const val NOTIF_ID_EPISODE_BASE = 4500
    const val NOTIF_ID_APP_UPDATE = 4401
    const val NOTIF_BASE_SOCIAL_FR = 7000
    const val NOTIF_BASE_SOCIAL_ACC = 7300
    const val NOTIF_BASE_SOCIAL_REC = 7600
    const val NOTIF_BASE_SOCIAL_WP = 7900

    const val EXTRA_NOTIF_ACTION = "com.anigui.app.NOTIF_ACTION"
    const val ACTION_OPEN_LATEST_EPISODE = "open_latest_episode"
    const val ACTION_OPEN_APP_UPDATE = "open_app_update"
    const val ACTION_OPEN_FRIENDS_REQUESTS = "open_friends_requests"
    const val ACTION_OPEN_FRIENDS_INBOX = "open_friends_inbox"
    const val ACTION_OPEN_RECOMMENDATION = "open_recommendation"
    const val EXTRA_ANILIST_ID = "com.anigui.app.NOTIF_ANILIST_ID"
    const val EXTRA_EPISODE_NO = "com.anigui.app.NOTIF_EPISODE_NO"
    const val EXTRA_ANIME_TITLE = "com.anigui.app.NOTIF_ANIME_TITLE"
    const val EXTRA_MEDIA_ID = "notif_media_id"
    const val EXTRA_MEDIA_TYPE = "notif_media_type"
    const val EXTRA_MEDIA_TITLE = "notif_media_title"
    const val EXTRA_MEDIA_POSTER = "notif_media_poster"
    const val EXTRA_RECOMMENDATION_ID = "notif_rec_id"

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun ensureChannels(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val s = stringsFor(language)

        val epChannel = NotificationChannel(
            CHANNEL_NEW_EPISODES,
            s.notifChannelNewEpisodesName,
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = s.notifChannelNewEpisodesDesc
            setShowBadge(true)
        }
        val updChannel = NotificationChannel(
            CHANNEL_APP_UPDATES,
            s.notifChannelAppUpdatesName,
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = s.notifChannelAppUpdatesDesc
            setShowBadge(true)
        }
        val socialChannel = NotificationChannel(
            CHANNEL_SOCIAL,
            s.notifChannelSocialName,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = s.notifChannelSocialDesc
            setShowBadge(true)
        }
        runCatching {
            nm.createNotificationChannel(epChannel)
            nm.createNotificationChannel(updChannel)
            nm.createNotificationChannel(socialChannel)
        }
    }

    fun notifyNewEpisodes(
        context: Context,
        alerts: List<LatestEpisodeAlert>,
        language: AppLanguage
    ): Boolean {
        if (alerts.isEmpty() || !canPostNotifications(context)) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        ensureChannels(context, language)
        val s = stringsFor(language)
        val locale = if (language == AppLanguage.Arabic) Locale("ar") else Locale.US

        var postedAny = false
        for (alert in alerts) {
            val notifId = NOTIF_ID_EPISODE_BASE + (alert.anilistId.hashCode() and 0x7FFF)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_NOTIF_ACTION, ACTION_OPEN_LATEST_EPISODE)
                putExtra(EXTRA_ANILIST_ID, alert.anilistId)
                putExtra(EXTRA_EPISODE_NO, alert.latestEp)
                putExtra(EXTRA_ANIME_TITLE, alert.anime.title)
            }
            val openPending = PendingIntent.getActivity(
                context,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val bodyText = String.format(locale, s.notifNewEpisodeBody, alert.latestEp)
            val coverBmp = fetchThumbnailBitmap(alert.anime.coverUrl)

            val builder = NotificationCompat.Builder(context, CHANNEL_NEW_EPISODES)
                .setSmallIcon(R.drawable.ic_stat_ema)
                .setContentTitle(alert.anime.title)
                .setContentText(bodyText)
                .setContentIntent(openPending)
                .setAutoCancel(true)
                .setGroup(GROUP_NEW_EPISODES)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            if (coverBmp != null) {
                builder.setLargeIcon(coverBmp)
            }

            if (runCatching { nm.notify(notifId, builder.build()) }.isSuccess) {
                postedAny = true
            }
        }

        if (alerts.size > 1 && postedAny) {
            val summaryIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val summaryPending = PendingIntent.getActivity(
                context,
                NOTIF_ID_EPISODES_SUMMARY,
                summaryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val summaryTitle = String.format(locale, s.notifNewEpisodesSummaryTitle, alerts.size)
            val inbox = NotificationCompat.InboxStyle().setBigContentTitle(summaryTitle)
            alerts.take(5).forEach { a ->
                inbox.addLine("${a.anime.title} — ${String.format(locale, s.notifNewEpisodeBody, a.latestEp)}")
            }
            val summaryNotif = NotificationCompat.Builder(context, CHANNEL_NEW_EPISODES)
                .setSmallIcon(R.drawable.ic_stat_ema)
                .setContentTitle(summaryTitle)
                .setContentText(alerts.joinToString(", ") { it.anime.title }.take(120))
                .setStyle(inbox)
                .setContentIntent(summaryPending)
                .setAutoCancel(true)
                .setGroup(GROUP_NEW_EPISODES)
                .setGroupSummary(true)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .build()
            runCatching { nm.notify(NOTIF_ID_EPISODES_SUMMARY, summaryNotif) }
        }
        return postedAny
    }

    fun notifyAppUpdate(
        context: Context,
        info: AppUpdateInfo,
        language: AppLanguage
    ): Boolean {
        if (!canPostNotifications(context)) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        ensureChannels(context, language)
        val s = stringsFor(language)
        val locale = if (language == AppLanguage.Arabic) Locale("ar") else Locale.US

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_NOTIF_ACTION, ACTION_OPEN_APP_UPDATE)
        }
        val openPending = PendingIntent.getActivity(
            context,
            NOTIF_ID_APP_UPDATE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = String.format(locale, s.notifAppUpdateTitle, info.version)
        val body = info.notes.ifBlank { s.notifAppUpdateBodyFallback }
        val bigText = info.fullNotes.ifBlank { body }

        val notif = NotificationCompat.Builder(context, CHANNEL_APP_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_ema)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        return runCatching { nm.notify(NOTIF_ID_APP_UPDATE, notif) }.isSuccess
    }

    fun cancelAppUpdateNotification(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NOTIF_ID_APP_UPDATE) }
    }

    fun notifySocialEvents(
        context: Context,
        eval: SocialNotificationEvaluation,
        language: AppLanguage
    ): Boolean {
        if (!eval.hasAnyNotifications || !canPostNotifications(context)) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        ensureChannels(context, language)
        val s = stringsFor(language)
        val locale = if (language == AppLanguage.Arabic) Locale("ar") else Locale.US
        var postedAny = false

        fun buildPending(notifId: Int, intent: Intent): PendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // 1. Incoming Friend Requests
        for (req in eval.newFriendRequests.take(4)) {
            val notifId = NOTIF_BASE_SOCIAL_FR + (req.friendshipId.hashCode() and 0xFF)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_NOTIF_ACTION, ACTION_OPEN_FRIENDS_REQUESTS)
            }
            val body = String.format(locale, s.notifSocialFriendReqBody, req.name.ifBlank { req.userId })
            val builder = NotificationCompat.Builder(context, CHANNEL_SOCIAL)
                .setSmallIcon(R.drawable.ic_stat_ema)
                .setContentTitle(s.notifSocialFriendReqTitle)
                .setContentText(body)
                .setContentIntent(buildPending(notifId, intent))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
            if (runCatching { nm.notify(notifId, builder.build()) }.isSuccess) {
                postedAny = true
            }
        }

        // 2. Friend Request Accepted
        for (friend in eval.acceptedFriends.take(4)) {
            val notifId = NOTIF_BASE_SOCIAL_ACC + (friend.id.hashCode() and 0xFF)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_NOTIF_ACTION, ACTION_OPEN_FRIENDS_REQUESTS)
            }
            val body = String.format(locale, s.notifSocialFriendAcceptedBody, friend.name.ifBlank { friend.id })
            val builder = NotificationCompat.Builder(context, CHANNEL_SOCIAL)
                .setSmallIcon(R.drawable.ic_stat_ema)
                .setContentTitle(s.notifSocialFriendAcceptedTitle)
                .setContentText(body)
                .setContentIntent(buildPending(notifId, intent))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            if (runCatching { nm.notify(notifId, builder.build()) }.isSuccess) {
                postedAny = true
            }
        }

        // 3. Friend Recommendations (Anime / Movie / Series)
        for (rec in eval.newRecommendations.take(4)) {
            val notifId = NOTIF_BASE_SOCIAL_REC + (rec.id.hashCode() and 0xFF)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_NOTIF_ACTION, ACTION_OPEN_RECOMMENDATION)
                putExtra(EXTRA_MEDIA_ID, rec.mediaId)
                putExtra(EXTRA_MEDIA_TYPE, rec.mediaType)
                putExtra(EXTRA_MEDIA_TITLE, rec.title)
                putExtra(EXTRA_MEDIA_POSTER, rec.posterUrl.orEmpty())
                putExtra(EXTRA_RECOMMENDATION_ID, rec.id)
            }
            val kindLabel = when {
                rec.mediaType.equals("movie", ignoreCase = true) || rec.mediaId.startsWith("mv_") -> s.notifSocialKindMovie
                rec.mediaType.equals("series", ignoreCase = true) || rec.mediaId.startsWith("tv_") -> s.notifSocialKindSeries
                else -> s.notifSocialKindAnime
            }
            val title = String.format(locale, s.notifSocialRecommendTitle, rec.senderName.ifBlank { rec.senderId }, kindLabel)
            val cleanNote = rec.note.trim()
            val body = if (cleanNote.isNotBlank()) "${rec.title} — $cleanNote" else rec.title
            val posterBmp = fetchThumbnailBitmap(rec.posterUrl)

            val builder = NotificationCompat.Builder(context, CHANNEL_SOCIAL)
                .setSmallIcon(R.drawable.ic_stat_ema)
                .setContentTitle(title)
                .setContentText(body)
                .setContentIntent(buildPending(notifId, intent))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
            if (cleanNote.isNotBlank()) {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
            }
            if (posterBmp != null) {
                builder.setLargeIcon(posterBmp)
            }
            if (runCatching { nm.notify(notifId, builder.build()) }.isSuccess) {
                postedAny = true
            }
        }

        // 4. Watch Party Invites
        for (inv in eval.newWatchInvites.take(4)) {
            val notifId = NOTIF_BASE_SOCIAL_WP + (inv.id.hashCode() and 0xFF)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_NOTIF_ACTION, ACTION_OPEN_FRIENDS_INBOX)
            }
            val epSuffix = if (inv.episodeLabel.isNotBlank()) " (${inv.episodeLabel})" else ""
            val body = String.format(
                locale,
                s.notifSocialWatchInviteBody,
                inv.senderName.ifBlank { inv.senderId },
                "${inv.title}$epSuffix"
            )
            val posterBmp = fetchThumbnailBitmap(inv.posterUrl)

            val builder = NotificationCompat.Builder(context, CHANNEL_SOCIAL)
                .setSmallIcon(R.drawable.ic_stat_ema)
                .setContentTitle(s.notifSocialWatchInviteTitle)
                .setContentText(body)
                .setContentIntent(buildPending(notifId, intent))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
            if (posterBmp != null) {
                builder.setLargeIcon(posterBmp)
            }
            if (runCatching { nm.notify(notifId, builder.build()) }.isSuccess) {
                postedAny = true
            }
        }

        return postedAny
    }

    private fun fetchThumbnailBitmap(url: String?): Bitmap? {
        val clean = url?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        return runCatching {
            val req = Request.Builder()
                .url(clean)
                .header("User-Agent", HttpClient.CHROME_UA)
                .build()
            HttpClient.clientWithTimeout(4, 5).newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }
        }.getOrNull()
    }
}
