package cz.pnote

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/** Widget na plochu: poznámky (připnuté nahoře) + tlačítko nové poznámky. */
class NotesWidget : AppWidgetProvider() {

    companion object {
        /** Zavolá NoteDb po každé změně. */
        /** Překreslí widget celý – po změně motivu. */
        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, NotesWidget::class.java))
            if (ids.isNotEmpty()) NotesWidget().onUpdate(ctx, mgr, ids)
        }

        fun light(ctx: Context) = Prefs(ctx).lightTheme

        @Suppress("DEPRECATION")
        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, NotesWidget::class.java))
            if (ids.isNotEmpty()) mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
        }
    }

    @Suppress("DEPRECATION")
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            val rv = RemoteViews(ctx.packageName, R.layout.widget)
            val light = light(ctx)
            rv.setInt(R.id.widget_root, "setBackgroundResource",
                if (light) R.drawable.widget_bg_light else R.drawable.widget_bg_dark)
            rv.setTextColor(R.id.widget_title, ctx.getColor(if (light) R.color.text_light else R.color.text_dark))
            val sc = Prefs(ctx).fontScale
            rv.setTextViewTextSize(R.id.widget_title, android.util.TypedValue.COMPLEX_UNIT_SP, 14f * sc)
            rv.setTextViewTextSize(R.id.widget_empty, android.util.TypedValue.COMPLEX_UNIT_SP, 12f * sc)
            rv.setTextColor(R.id.widget_empty, ctx.getColor(if (light) R.color.dim_light else R.color.dim_dark))
            // se zámkem widget poznámky neukazuje
            rv.setTextViewText(R.id.widget_empty,
                if (Prefs(ctx).lockOn) "PNote je zamčený\nklepni na název" else "Žádné poznámky")

            val svc = Intent(ctx, NotesWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            rv.setRemoteAdapter(R.id.widget_list, svc)
            rv.setEmptyView(R.id.widget_list, R.id.widget_empty)

            // klepnutí na poznámku – id doplní položka seznamu
            val open = Intent(ctx, EditorActivity::class.java).setAction("cz.pnote.OPEN")
            rv.setPendingIntentTemplate(
                R.id.widget_list,
                PendingIntent.getActivity(
                    ctx, 2, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
            )

            val add = Intent(ctx, EditorActivity::class.java).setAction("cz.pnote.NEW")
            rv.setOnClickPendingIntent(
                R.id.widget_add,
                PendingIntent.getActivity(ctx, 1, add, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )

            val app = Intent(ctx, MainActivity::class.java)
            rv.setOnClickPendingIntent(
                R.id.widget_title,
                PendingIntent.getActivity(ctx, 3, app, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )

            mgr.updateAppWidget(id, rv)
        }
        mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
    }
}

class NotesWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Factory(private val ctx: Context) : RemoteViewsFactory {
        private var notes: List<Note> = emptyList()

        override fun onCreate() {}
        override fun onDestroy() {}

        override fun onDataSetChanged() {
            if (Prefs(ctx).lockOn) {
                notes = emptyList()
                return
            }
            notes = NoteDb.get(ctx).all()
                .filter { !it.inTrash }
                .sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.updated })
                .take(40)
        }

        override fun getCount() = notes.size

        override fun getViewAt(position: Int): RemoteViews {
            val n = notes.getOrNull(position) ?: return RemoteViews(ctx.packageName, R.layout.widget_item)
            val rv = RemoteViews(ctx.packageName, R.layout.widget_item)
            val light = NotesWidget.light(ctx)
            rv.setInt(R.id.item_root, "setBackgroundResource",
                if (light) R.drawable.widget_item_light else R.drawable.widget_item_dark)
            rv.setTextColor(R.id.item_title, ctx.getColor(if (light) R.color.text_light else R.color.text_dark))
            val sc = Prefs(ctx).fontScale
            rv.setTextViewTextSize(R.id.item_title, android.util.TypedValue.COMPLEX_UNIT_SP, 14f * sc)
            rv.setTextViewTextSize(R.id.item_preview, android.util.TypedValue.COMPLEX_UNIT_SP, 12f * sc)
            rv.setTextColor(R.id.item_preview, ctx.getColor(if (light) R.color.dim_light else R.color.dim_dark))
            val title = n.displayTitle().ifEmpty { if (n.checklist) "Kontrolní seznam" else "Bez názvu" }
            rv.setTextViewText(R.id.item_title, (if (n.pinned) "● " else "") + title)
            val preview = n.preview().take(300)
            rv.setTextViewText(R.id.item_preview, preview)
            rv.setViewVisibility(R.id.item_preview, if (preview.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE)
            rv.setOnClickFillInIntent(R.id.item_root, Intent().putExtra(EditorActivity.EXTRA_ID, n.id))
            return rv
        }

        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = notes.getOrNull(position)?.id ?: position.toLong()
        override fun hasStableIds() = true
    }
}

/** Dlaždice v rychlém nastavení: nová poznámka. */
class NewNoteTile : TileService() {
    override fun onClick() {
        super.onClick()
        val i = Intent(this, EditorActivity::class.java)
            .setAction("cz.pnote.NEW")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 4, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
        } else {
            startLegacy(i)
        }
    }

    @Suppress("DEPRECATION")
    private fun startLegacy(i: Intent) {
        startActivityAndCollapse(i)
    }
}
