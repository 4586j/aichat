package com.qiyi.companion.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.qiyi.companion.MainActivity
import com.qiyi.companion.R

/**
 * Native zero-dependency Android home-screen widget for QiYi Companion.
 * Provides 1-tap shortcuts to Voice Input, Quick Chat, and Workshop Mini-Apps.
 */
class QiYiGardenWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (widgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, widgetId)
        }
    }

    companion object {
        fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_qiyi_garden)

            val voiceIntent = Intent(context, MainActivity::class.java).apply {
                action = "com.qiyi.companion.WIDGET_VOICE"
                putExtra(MainActivity.EXTRA_LAUNCH_VOICE_INPUT, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val chatIntent = Intent(context, MainActivity::class.java).apply {
                action = "com.qiyi.companion.WIDGET_CHAT"
                putExtra(MainActivity.EXTRA_LAUNCH_TAB, 0)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val workshopIntent = Intent(context, MainActivity::class.java).apply {
                action = "com.qiyi.companion.WIDGET_WORKSHOP"
                putExtra(MainActivity.EXTRA_LAUNCH_TAB, 3)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            views.setOnClickPendingIntent(
                R.id.widget_btn_voice,
                PendingIntent.getActivity(context, 101, voiceIntent, flags)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_chat,
                PendingIntent.getActivity(context, 102, chatIntent, flags)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_workshop,
                PendingIntent.getActivity(context, 103, workshopIntent, flags)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
