package cz.pnote

import android.annotation.TargetApi
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

class PNoteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Lock.install(this)
    }
}

/**
 * Zámek aplikace. Po spuštění je zamčeno; po odchodu na pozadí se zamkne,
 * pokud tam aplikace byla aspoň [Prefs.lockTimeout].
 */
object Lock {
    private var locked = true
    private var started = 0
    private var wentBg = false
    private var bgAt = 0L
    /** do té doby se nezamyká návrat z výběru souboru nebo sdílení spuštěného z PNote */
    private var keepUntil = 0L

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                if (started == 0 && wentBg) {
                    wentBg = false
                    val now = System.currentTimeMillis()
                    if (now < keepUntil) {
                        keepUntil = 0L
                    } else if (now - bgAt >= Prefs(a).lockTimeout) {
                        locked = true
                    }
                }
                started++
            }

            override fun onActivityStopped(a: Activity) {
                started = maxOf(0, started - 1)
                if (started == 0 && !a.isChangingConfigurations) {
                    wentBg = true
                    bgAt = System.currentTimeMillis()
                }
            }

            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    fun isLocked(ctx: Context) = locked && Prefs(ctx).lockOn

    fun unlock() {
        locked = false
    }

    fun lockNow() {
        locked = true
    }

    /** Volat před otevřením výběru souboru nebo sdílení – návrat do 10 minut se nezamkne. */
    fun allowExternal() {
        keepUntil = System.currentTimeMillis() + 10 * 60 * 1000L
    }
}

/** V onResume: je-li zamčeno, schová obsah a ukáže zámek. Vrací true, když je zamčeno. */
fun Activity.lockGuard(): Boolean {
    val content = findViewById<View>(android.R.id.content)
    if (Lock.isLocked(this)) {
        content?.visibility = View.INVISIBLE
        startActivity(
            Intent(this, LockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        return true
    }
    content?.visibility = View.VISIBLE
    return false
}

/** Se zámkem: obsah se neukáže v přehledu aplikací a nejde ho vyfotit. */
fun Activity.secureWindow(always: Boolean = false) {
    if (always || Prefs(this).lockOn) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

/** Má telefon nastavený otisk nebo obličej, který PNote může použít? */
fun Context.biometricAvailable(): Boolean = when {
    Build.VERSION.SDK_INT >= 30 -> bioCheck30()
    Build.VERSION.SDK_INT == 29 -> bioCheck29()
    Build.VERSION.SDK_INT == 28 -> packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
    else -> false
}

@TargetApi(30)
private fun Context.bioCheck30(): Boolean {
    val bm = getSystemService(BiometricManager::class.java) ?: return false
    return bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
}

@TargetApi(29)
@Suppress("DEPRECATION")
private fun Context.bioCheck29(): Boolean {
    val bm = getSystemService(BiometricManager::class.java) ?: return false
    return bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
}

/** Obrazovka zámku: odemknutí, nastavení nového PINu, ověření (před vypnutím zámku / změnou PINu). */
class LockActivity : Activity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val UNLOCK = 0
        const val SETUP = 1
        const val VERIFY = 2

        private const val MIN = 4
        private const val MAX = 8
        private const val FREE_TRIES = 5
    }

    private var mode = UNLOCK
    private lateinit var prefs: Prefs
    private lateinit var titleView: TextView
    private lateinit var dots: TextView
    private lateinit var msg: TextView
    private val entered = StringBuilder()
    private var first: String? = null
    private var autoBio = true
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (lockoutLeft() > 0) {
                showLockout()
                handler.postDelayed(this, 1000)
            } else {
                msg.text = ""
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        P.init(this)
        setTheme(P.themeRes)
        secureWindow(always = true)
        prefs = Prefs(this)
        mode = intent.getIntExtra(EXTRA_MODE, UNLOCK)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        root.addView(View(this), lp(MATCH, 0, 1f))
        root.addView(label("PNote", P.SIZE_NAME, P.TEXT, head = true).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
        titleView = label("", P.SIZE_ROW, P.TEXT).apply { gravity = Gravity.CENTER }
        root.addView(titleView, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        dots = label("", P.SIZE_BIG, P.TEXT, head = true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.3f
        }
        root.addView(dots, lp(MATCH, dp(48)).apply { topMargin = dp(16) })
        msg = label("", P.SIZE_LABEL, P.DIM).apply { gravity = Gravity.CENTER }
        root.addView(msg, lp(MATCH, WRAP).apply { topMargin = dp(4); bottomMargin = dp(20) })

        val bio = mode != SETUP && prefs.bio && biometricAvailable()
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf(if (mode == SETUP) "OK" else if (bio) "Otisk" else "", "0", "⌫")
        )
        for (r in rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for (k in r) row.addView(key(k), lp(dp(72), dp(72)).apply { setMargins(dp(8), dp(6), dp(8), dp(6)) })
            root.addView(row, lp(MATCH, WRAP))
        }

        if (mode != UNLOCK) {
            root.addView(pill("Zrušit") { cancel() }, lp(WRAP, WRAP).apply { topMargin = dp(16) })
        }
        root.addView(View(this), lp(MATCH, 0, 1f))

        setContentView(root)
        edgeToEdge(root)

        if (Build.VERSION.SDK_INT >= 33) registerBack()
        setTitleText()
        updateDots()
    }

    @TargetApi(33)
    private fun registerBack() {
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
    }

    @Deprecated("Activity API")
    @Suppress("DEPRECATION")
    override fun onBackPressed() = back()

    private fun back() {
        if (mode == UNLOCK) moveTaskToBack(true) else cancel()
    }

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (lockoutLeft() > 0) handler.post(tick)
        if (autoBio && mode != SETUP && prefs.bio && biometricAvailable()) {
            autoBio = false
            window.decorView.post { showBio() }
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun key(k: String): View = label(k, if (k.length == 1) P.SIZE_NAME else P.SIZE_PILL, P.TEXT, head = k.length == 1).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        if (k.isEmpty()) return@apply
        background = ripple(
            if (k == "OK") rounded(P.BLUE, dpf(999)) else rounded(P.SURFACE, dpf(999), P.LINE, dp(1))
        )
        if (k == "OK") setTextColor(P.ON_ACCENT)
        contentDescription = when (k) {
            "⌫" -> "Smazat"
            "Otisk" -> "Odemknout otiskem nebo obličejem"
            else -> k
        }
        setOnClickListener { press(k) }
    }

    private fun press(k: String) {
        when (k) {
            "⌫" -> if (entered.isNotEmpty()) entered.deleteCharAt(entered.length - 1)
            "Otisk" -> showBio()
            "OK" -> submitSetup()
            else -> {
                if (mode != SETUP && lockoutLeft() > 0) return
                if (entered.length < MAX) entered.append(k)
                if (mode != SETUP && entered.length == prefs.pinLen) {
                    updateDots()
                    check()
                    return
                }
            }
        }
        updateDots()
    }

    private fun updateDots() {
        dots.text = if (mode == SETUP) "●".repeat(entered.length).ifEmpty { " " }
        else "●".repeat(entered.length) + "○".repeat((prefs.pinLen - entered.length).coerceAtLeast(0))
    }

    private fun setTitleText() {
        titleView.text = when (mode) {
            SETUP -> if (first == null) "Nový PIN ($MIN–$MAX číslic)" else "Zadej PIN ještě jednou"
            VERIFY -> "Zadej současný PIN"
            else -> "Zadej PIN"
        }
    }

    // ---------- odemknutí / ověření ----------

    private fun lockoutLeft(): Long = (prefs.lockoutUntil - System.currentTimeMillis()).coerceAtLeast(0)

    private fun showLockout() {
        msg.text = "Moc pokusů. Zkus to za " + ((lockoutLeft() + 999) / 1000) + " s"
    }

    private fun check() {
        val pin = entered.toString()
        entered.clear()
        if (PinHash.matches(pin, prefs.pinSalt, prefs.pinHash)) {
            success()
            return
        }
        val fails = prefs.pinFails + 1
        prefs.pinFails = fails
        if (fails >= FREE_TRIES) {
            prefs.lockoutUntil = System.currentTimeMillis() + 30_000L * (fails - FREE_TRIES + 1)
            handler.removeCallbacks(tick)
            handler.post(tick)
        } else {
            msg.text = "Špatný PIN"
        }
        updateDots()
    }

    private fun success() {
        prefs.pinFails = 0
        prefs.lockoutUntil = 0L
        if (mode == UNLOCK) Lock.unlock()
        setResult(RESULT_OK)
        finish()
    }

    private fun showBio() {
        if (Build.VERSION.SDK_INT >= 28 && biometricAvailable()) bioPrompt()
    }

    @TargetApi(28)
    private fun bioPrompt() {
        val b = BiometricPrompt.Builder(this)
            .setTitle(if (mode == VERIFY) "Ověření" else "Odemknout PNote")
            .setNegativeButton("Použít PIN", mainExecutor) { _, _ -> }
        if (Build.VERSION.SDK_INT >= 29) b.setConfirmationRequired(false)
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        try {
            b.build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    success()
                }
            })
        } catch (e: Exception) {
            msg.text = "Otisk teď nejde použít"
        }
    }

    // ---------- nový PIN ----------

    private fun submitSetup() {
        val pin = entered.toString()
        entered.clear()
        if (first == null) {
            if (pin.length < MIN) {
                msg.text = "PIN musí mít aspoň $MIN číslice"
            } else {
                first = pin
                msg.text = ""
            }
        } else if (pin == first) {
            prefs.setPin(pin)
            prefs.lockOn = true
            Lock.unlock()
            setResult(RESULT_OK)
            finish()
            return
        } else {
            first = null
            msg.text = "PINy se neshodují, zkus to znovu"
        }
        setTitleText()
        updateDots()
    }
}
