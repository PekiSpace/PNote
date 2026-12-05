package cz.pnote

import android.Manifest
import android.annotation.TargetApi
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- štítky a barvy ----------

object Labels {
    fun parse(s: String): List<String> =
        s.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    fun join(l: List<String>): String = l.joinToString(", ")
}

object NoteColors {
    val names = listOf("Bez barvy", "Rubínová", "Modrá", "Zelená", "Žlutá", "Fialová", "Šedá")
    private val values = intArrayOf(
        0,
        0xFFA3303D.toInt(),
        0xFF3D6DB5.toInt(),
        0xFF3E8A5E.toInt(),
        0xFFC9A227.toInt(),
        0xFF7A5BB0.toInt(),
        0xFF8A8A96.toInt()
    )

    val count get() = values.size

    fun of(i: Int): Int = values.getOrElse(i) { 0 }
}

// ---------- vrácení přesunu do koše ----------

/** Poslední poznámka přesunutá do koše – hlavní obrazovka nabídne „Vrátit“. */
object TrashUndo {
    private var id = 0L
    private var at = 0L

    fun set(noteId: Long) {
        id = noteId
        at = System.currentTimeMillis()
    }

    /** id poznámky, pokud je to čerstvé (do 10 s), a zapomene ho */
    fun take(): Long? {
        val r = if (id != 0L && System.currentTimeMillis() - at < 10_000) id else null
        id = 0L
        return r
    }
}

// ---------- připomínky ----------

object Reminders {
    private const val CHANNEL = "remind"

    private fun intent(ctx: Context, id: Long) =
        Intent(ctx, ReminderReceiver::class.java).setAction("cz.pnote.REMIND").putExtra(EditorActivity.EXTRA_ID, id)

    /** Naplánuje připomínku poznámky; minulou, smazanou nebo žádnou zruší. */
    fun schedule(ctx: Context, n: Note) {
        if (n.id == 0L) return
        if (n.remind <= System.currentTimeMillis() || n.inTrash) {
            cancel(ctx, n.id)
            return
        }
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            ctx, n.id.toInt(), intent(ctx, n.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (canExact(am)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, n.remind, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, n.remind, pi)
    }

    private fun canExact(am: AlarmManager): Boolean =
        if (Build.VERSION.SDK_INT >= 31) canExact31(am) else true

    @TargetApi(31)
    private fun canExact31(am: AlarmManager) = am.canScheduleExactAlarms()

    fun cancel(ctx: Context, id: Long) {
        val pi = PendingIntent.getBroadcast(
            ctx, id.toInt(), intent(ctx, id),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        ctx.getSystemService(AlarmManager::class.java)?.cancel(pi)
        pi.cancel()
    }

    fun rescheduleAll(ctx: Context) {
        for (n in NoteDb.get(ctx).withReminders()) schedule(ctx, n)
    }

    fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Připomínky", NotificationManager.IMPORTANCE_HIGH).apply {
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            )
        }
    }

    fun canNotify(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(ctx: Context, n: Note) {
        if (!canNotify(ctx)) return
        channel(ctx)
        val locked = Prefs(ctx).lockOn
        val title = if (locked) "Připomínka" else n.displayTitle().ifEmpty { if (n.checklist) "Kontrolní seznam" else "Bez názvu" }
        val text = if (locked) "Poznámka v PNote" else n.preview().take(300)
        val open = PendingIntent.getActivity(
            ctx, n.id.toInt(),
            Intent(ctx, EditorActivity::class.java)
                .setAction("cz.pnote.OPEN")
                .putExtra(EditorActivity.EXTRA_ID, n.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setColor(P.BLUE)
            .build()
        ctx.getSystemService(NotificationManager::class.java)?.notify(n.id.toInt(), notif)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra(EditorActivity.EXTRA_ID, 0L)
        if (id == 0L) return
        val db = NoteDb.get(ctx)
        val n = db.get(id) ?: return
        if (n.inTrash || n.remind == 0L) return
        n.remind = 0
        db.save(n)
        Reminders.show(ctx, n)
    }
}

/** Po restartu telefonu nebo aktualizaci aplikace znovu naplánovat připomínky a zálohu. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val app = ctx.applicationContext
                val pending = goAsync()
                Thread {
                    try {
                        Reminders.rescheduleAll(app)
                        AutoBackup.schedule(app)
                    } finally {
                        pending.finish()
                    }
                }.start()
            }
        }
    }
}

// ---------- automatická záloha ----------

/** Jednou denně záloha do složky, kterou si uživatel vybral. Drží se posledních [KEEP] souborů. */
object AutoBackup {
    private const val JOB_ID = 7101
    private const val KEEP = 7
    private const val PREFIX = "PNote_auto_"
    private const val DAY = 24 * 60 * 60 * 1000L

    fun enabled(ctx: Context) = Prefs(ctx).autoBackupDir.isNotEmpty()

    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (!enabled(ctx)) {
            js.cancel(JOB_ID)
            return
        }
        if (js.getPendingJob(JOB_ID) != null) return
        js.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(ctx, AutoBackupJob::class.java))
                .setPeriodic(DAY)
                .setPersisted(true)
                .build()
        )
    }

    /** Při otevření aplikace: zálohovat, pokud je poslední záloha starší než den. */
    fun runIfDue(ctx: Context) {
        val p = Prefs(ctx)
        if (!enabled(ctx) || System.currentTimeMillis() - p.lastAutoBackup < DAY) return
        val app = ctx.applicationContext
        Thread { run(app) }.start()
    }

    @Synchronized
    fun run(ctx: Context): Boolean {
        val p = Prefs(ctx)
        val dir = p.autoBackupDir
        if (dir.isEmpty()) return false
        return try {
            val tree = Uri.parse(dir)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val plain = Backup.toJson(NoteDb.get(ctx).all())
            val pw = p.autoBackupPassword
            val data = if (pw.isEmpty()) plain else BackupCrypto.encrypt(plain, pw)
            val name = PREFIX + SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.ROOT).format(Date()) + ".json"
            val doc = DocumentsContract.createDocument(ctx.contentResolver, parent, "application/json", name)
                ?: error("Soubor ve složce nejde vytvořit")
            ctx.contentResolver.openOutputStream(doc, "wt")?.use {
                it.write(data.toByteArray(Charsets.UTF_8))
            } ?: error("Soubor nejde zapsat")
            cleanup(ctx, tree)
            p.lastAutoBackup = System.currentTimeMillis()
            p.autoBackupError = ""
            true
        } catch (e: Exception) {
            p.autoBackupError = e.message ?: e.javaClass.simpleName
            false
        }
    }

    private fun cleanup(ctx: Context, tree: Uri) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val files = ArrayList<Pair<String, String>>()
        ctx.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (name.startsWith(PREFIX)) files.add(name to c.getString(0))
            }
        }
        files.sortedByDescending { it.first }.drop(KEEP).forEach {
            try {
                DocumentsContract.deleteDocument(ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, it.second))
            } catch (e: Exception) {
            }
        }
    }
}

class AutoBackupJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            val ok = AutoBackup.run(applicationContext)
            jobFinished(params, !ok)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
