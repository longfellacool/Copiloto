package com.christian.copiloto

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/**
 * Made to be used at a glance (or not at all): opening the app
 * ("Hey Google, open Copiloto") starts reading right away.
 *
 * Layout, top to bottom: name + live status pill, update banner,
 * one big round mic button, what's happening now, recent activity.
 * Before access is granted, a setup card takes the mic's place.
 */
class MainActivity : Activity() {

    // Colors
    private val bgTop = Color.parseColor("#11151F")
    private val bgBottom = Color.parseColor("#07080C")
    private val card = Color.parseColor("#171B26")
    private val textMain = Color.parseColor("#F4F6FB")
    private val textSoft = Color.parseColor("#8A93A6")
    private val blue = Color.parseColor("#2F6BFF")
    private val cyan = Color.parseColor("#22C3E6")
    private val red = Color.parseColor("#FF4D5E")
    private val redDark = Color.parseColor("#D92D4A")
    private val green = Color.parseColor("#2BD98A")
    private val amber = Color.parseColor("#FFB547")

    private lateinit var pill: LinearLayout
    private lateinit var pillDot: View
    private lateinit var pillText: TextView
    private lateinit var updateBanner: TextView

    private lateinit var setupCard: LinearLayout
    private lateinit var setupStep: TextView
    private lateinit var setupTitle: TextView
    private lateinit var setupBody: TextView
    private lateinit var setupButton: TextView

    private lateinit var micArea: LinearLayout
    private lateinit var micButton: FrameLayout
    private lateinit var micIcon: ImageView
    private lateinit var ring: View
    private lateinit var hint: TextView
    private lateinit var status: TextView

    private lateinit var activityCard: LinearLayout
    private lateinit var logView: TextView

    private lateinit var settingsPanel: LinearLayout
    private lateinit var autoSwitch: Switch
    private lateinit var hearChip: TextView
    private lateinit var replyChip: TextView
    private lateinit var translateNote: TextView
    private var settingsOpen = false

    private var pulse: ValueAnimator? = null
    private var lastStatus = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = bgBottom

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        content.addView(header())
        content.addView(updateBannerView(), lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
        content.addView(setupCardView(), lp(MATCH_PARENT, 0, 1f).apply { topMargin = dp(24) })
        content.addView(micAreaView(), lp(MATCH_PARENT, 0, 1f))
        content.addView(settingsPanelView(), lp(MATCH_PARENT, 0, 1f).apply { topMargin = dp(20) })
        content.addView(activityCardView(), lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })

        val root = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(bgTop, bgBottom))
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        // Keep content clear of the status bar and gesture bar (Android 15 draws edge to edge).
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(root)

        // Quiet check for a newer version. Never interrupts reading; you tap to install.
        Updater.checkInBackground(this) { name ->
            runOnUiThread {
                updateBanner.text = "⬇  Update ready: $name  ·  Tap to install"
                updateBanner.visibility = View.VISIBLE
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasNotificationAccess() && hasMic()) {
            askForNotificationPermissionOnce()
            AssistantService.start(this) // opening the app = "read my messages"
        }
        // Live log while the screen is open. Reading itself keeps going in the
        // background (AssistantService) when you leave, until it's done or you say stop.
        AssistantService.listener = { text -> runOnUiThread { onLog(text) } }
        showHistory()
        render()
    }

    override fun onPause() {
        super.onPause()
        AssistantService.listener = null
        pulse?.cancel(); pulse = null
    }

    // ---- What's on screen ----

    private fun render() {
        val needsAccess = !hasNotificationAccess()
        val needsMic = !needsAccess && !hasMic()
        val setup = needsAccess || needsMic
        val showSettings = settingsOpen && !setup
        setupCard.visibility = if (setup) View.VISIBLE else View.GONE
        micArea.visibility = if (setup || showSettings) View.GONE else View.VISIBLE
        settingsPanel.visibility = if (showSettings) View.VISIBLE else View.GONE
        activityCard.visibility = if (setup || showSettings || logView.text.isNullOrEmpty()) View.GONE else View.VISIBLE

        when {
            needsAccess -> {
                setupStep.text = "STEP 1 OF 2"
                setupTitle.text = "See your messages"
                setupBody.text = "Turn on Copiloto under Notification access so it can catch " +
                    "new WhatsApp and text messages. Nothing leaves your phone."
                setupButton.text = "Allow access"
                setPill(amber, "Setup")
                return
            }
            needsMic -> {
                setupStep.text = "STEP 2 OF 2"
                setupTitle.text = "Hear your replies"
                setupBody.text = "Let Copiloto use the microphone so you can answer by voice, " +
                    "in English or Spanish."
                setupButton.text = "Allow microphone"
                setPill(amber, "Setup")
                return
            }
        }

        val running = AssistantService.running
        val listening = running && (lastStatus.startsWith("Listening") || lastStatus.startsWith("Escuchando"))
        when {
            listening -> setPill(green, "Listening")
            running -> setPill(cyan, "Reading")
            else -> setPill(textSoft, "Ready")
        }
        micButton.background = ripple(circle(if (running) intArrayOf(red, redDark) else intArrayOf(cyan, blue)))
        micIcon.setImageResource(if (running) R.drawable.ic_stop else R.drawable.ic_mic)
        micButton.contentDescription = if (running) "Stop reading" else "Read my messages"
        hint.text = if (running) "Tap to stop" else "Tap to read messages"
        if (!running && lastStatus.isEmpty()) status.text = "Say “Hey Google, open Copiloto”\nor tap the mic."
        setPulse(running, if (listening) green else cyan)
    }

    private fun onLog(text: String) {
        if (text.isNotEmpty()) {
            lastStatus = text
            status.text = text
        }
        showHistory()
        render()
    }

    private fun showHistory() {
        // Newest first, a few lines: enough to see what it heard without clutter.
        logView.text = synchronized(AssistantService.history) {
            AssistantService.history.toList().takeLast(5).reversed().joinToString("\n")
        }
    }

    private fun setPill(color: Int, label: String) {
        (pillDot.background as GradientDrawable).setColor(color)
        pillText.text = label
        pillText.setTextColor(color)
        (pill.background as GradientDrawable).setColor(withAlpha(color, 0.14f))
    }

    /** A soft ring that breathes out from the mic while it's working. */
    private fun setPulse(on: Boolean, color: Int) {
        (ring.background as GradientDrawable).setStroke(dp(3), color)
        if (!on) {
            pulse?.cancel(); pulse = null
            ring.alpha = 0f
            return
        }
        if (pulse != null) return
        pulse = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                ring.scaleX = 1f + 0.28f * f
                ring.scaleY = 1f + 0.28f * f
                ring.alpha = 0.7f * (1f - f)
            }
            start()
        }
    }

    // ---- Building the views ----

    private fun header() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply {
            text = "Copiloto"
            textSize = 26f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(textMain)
            letterSpacing = -0.01f
        }, lp(0, WRAP_CONTENT, 1f))

        pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(14), dp(6))
            background = rounded(withAlpha(textSoft, 0.14f), dp(100).toFloat())
        }
        pillDot = View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL } }
        pillText = TextView(context).apply {
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        pill.addView(pillDot, lp(dp(8), dp(8)).apply { marginEnd = dp(8) })
        pill.addView(pillText)
        addView(pill)

        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_settings)
            setColorFilter(textSoft)
            contentDescription = "Settings"
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = ripple(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(card) })
            isClickable = true
            setOnClickListener { tap(it); settingsOpen = !settingsOpen; refreshSettings(); render() }
        }, lp(dp(44), dp(44)).apply { marginStart = dp(10) })
    }

    // ---- Settings ----

    private fun settingsPanelView() = LinearLayout(this).apply {
        settingsPanel = this
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE

        addView(TextView(context).apply {
            text = "Settings"
            textSize = 28f
            setTextColor(textMain)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })

        val group = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(card, dp(24).toFloat())
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }

        autoSwitch = Switch(context).apply {
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.WHITE, Color.parseColor("#C3C9D6")))
            trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(blue, Color.parseColor("#3A4152")))
            setOnCheckedChangeListener { _, on -> Prefs.setAutoRead(this@MainActivity, on) }
        }
        group.addView(settingRow("Read messages as they arrive",
            "Reads new texts out loud right away. To answer by voice, keep Copiloto open on screen.",
            autoSwitch))
        group.addView(divider())

        hearChip = chip { cycle(Prefs.hearIn(this@MainActivity)).let { Prefs.setHearIn(this@MainActivity, it); prepare(it) } }
        group.addView(settingRow("Translate messages I hear",
            "Reads each message to you in this language.", hearChip))
        group.addView(divider())

        replyChip = chip { cycle(Prefs.replyIn(this@MainActivity)).let { Prefs.setReplyIn(this@MainActivity, it); prepare(it) } }
        group.addView(settingRow("Translate my replies",
            "Say it in any language, it's sent in this one. You hear it before it sends.", replyChip))

        addView(group, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })

        translateNote = TextView(context).apply {
            textSize = 13f
            setTextColor(textSoft)
            setLineSpacing(dp(3).toFloat(), 1f)
            text = "Translation runs on your phone and works without signal once its language pack (about 30 MB) is downloaded."
        }
        addView(translateNote, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14); marginStart = dp(4); marginEnd = dp(4) })

        addView(TextView(context).apply {
            text = "Done"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = ripple(GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(cyan, blue))
                .apply { cornerRadius = dp(100).toFloat() })
            isClickable = true
            setOnClickListener { tap(it); settingsOpen = false; render() }
        }, lp(MATCH_PARENT, dp(56)).apply { topMargin = dp(20) })

        addView(TextView(context).apply {
            val version = try {
                packageManager.getPackageInfo(packageName, 0).versionName
            } catch (_: Exception) { null }
            text = "Coded by Chris Esquivel" + (version?.let { "  ·  v$it" } ?: "")
            textSize = 13f
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            setTextColor(textSoft)
        }, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(18) })
    }

    private fun settingRow(title: String, subtitle: String, control: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(16), 0, dp(16))
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(context).apply {
            text = title
            textSize = 17f
            setTextColor(textMain)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        texts.addView(TextView(context).apply {
            text = subtitle
            textSize = 13f
            setTextColor(textSoft)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        addView(texts, lp(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(14) })
        addView(control)
    }

    private fun divider() = View(this).apply { setBackgroundColor(Color.parseColor("#252B38")) }
        .also { it.layoutParams = lp(MATCH_PARENT, dp(1)) }

    private fun chip(onTap: () -> Unit) = TextView(this).apply {
        textSize = 14f
        gravity = Gravity.CENTER
        minWidth = dp(92)
        setPadding(dp(14), dp(9), dp(14), dp(9))
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        isClickable = true
        setOnClickListener { tap(it); onTap(); refreshSettings() }
    }

    /** Off -> Español -> English -> Off */
    private fun cycle(l: Lang?): Lang? = when (l) { null -> Lang.ES; Lang.ES -> Lang.EN; Lang.EN -> null }

    private fun label(l: Lang?) = when (l) { null -> "Off"; Lang.ES -> "Español"; Lang.EN -> "English" }

    private fun refreshSettings() {
        autoSwitch.isChecked = Prefs.autoRead(this)
        for ((chipView, value) in listOf(hearChip to Prefs.hearIn(this), replyChip to Prefs.replyIn(this))) {
            chipView.text = label(value)
            chipView.setTextColor(if (value == null) textSoft else Color.WHITE)
            chipView.background = ripple(rounded(if (value == null) Color.parseColor("#252B38") else blue, dp(100).toFloat()))
        }
    }

    /** Fetches the language pack now, so translating in the car is instant. */
    private fun prepare(l: Lang?) {
        l ?: return
        translateNote.text = "Downloading the ${label(l)} language pack…"
        Translator.prepare(l) { ok ->
            runOnUiThread {
                translateNote.text = if (ok) "${label(l)} is ready. Translation works without signal now."
                    else "Couldn't download the language pack yet. It will try again when you have signal."
            }
        }
    }

    private fun updateBannerView() = TextView(this).apply {
        updateBanner = this
        visibility = View.GONE
        textSize = 15f
        setTextColor(textMain)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(18), dp(14), dp(18), dp(14))
        background = ripple(rounded(withAlpha(blue, 0.22f), dp(16).toFloat()))
        isClickable = true
        setOnClickListener { Updater.install(this@MainActivity) }
    }

    private fun setupCardView() = LinearLayout(this).apply {
        setupCard = this
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL

        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            background = rounded(card, dp(28).toFloat())
        }
        setupStep = TextView(context).apply {
            textSize = 12f
            letterSpacing = 0.12f
            setTextColor(cyan)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        setupTitle = TextView(context).apply {
            textSize = 28f
            setTextColor(textMain)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        setupBody = TextView(context).apply {
            textSize = 16f
            setTextColor(textSoft)
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        setupButton = TextView(context).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = ripple(GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(cyan, blue))
                .apply { cornerRadius = dp(100).toFloat() })
            isClickable = true
            setOnClickListener { tap(it); onSetupButton() }
        }
        inner.addView(setupStep)
        inner.addView(setupTitle, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        inner.addView(setupBody, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        inner.addView(setupButton, lp(MATCH_PARENT, dp(60)).apply { topMargin = dp(28) })
        addView(inner, lp(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun micAreaView() = LinearLayout(this).apply {
        micArea = this
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER

        val size = dp(200)
        val stack = FrameLayout(context).apply { clipChildren = false }
        ring = View(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            alpha = 0f
        }
        micButton = FrameLayout(context).apply {
            isClickable = true
            elevation = dp(12).toFloat()
            setOnClickListener { tap(it); onMicButton() }
        }
        micIcon = ImageView(context).apply { setColorFilter(Color.WHITE) }
        micButton.addView(micIcon, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))
        stack.addView(ring, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        stack.addView(micButton, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        addView(stack, lp(size + dp(80), size + dp(80)))
        clipChildren = false

        hint = TextView(context).apply {
            textSize = 14f
            setTextColor(textSoft)
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
        }
        addView(hint, lp(WRAP_CONTENT, WRAP_CONTENT))

        status = TextView(context).apply {
            textSize = 22f
            setTextColor(textMain)
            gravity = Gravity.CENTER
            maxLines = 4
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        addView(status, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(20) })
    }

    private fun activityCardView() = LinearLayout(this).apply {
        activityCard = this
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = rounded(card, dp(20).toFloat())
        addView(TextView(context).apply {
            text = "RECENT ACTIVITY"
            textSize = 11f
            letterSpacing = 0.12f
            setTextColor(textSoft)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        logView = TextView(context).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#C3C9D6"))
            setLineSpacing(dp(4).toFloat(), 1f)
            maxLines = 5
        }
        addView(logView, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    // ---- Buttons ----

    private fun onSetupButton() {
        when {
            !hasNotificationAccess() ->
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            !hasMic() ->
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    private fun onMicButton() {
        if (AssistantService.running) AssistantService.stop(this) else AssistantService.start(this)
        // The service reports back through the log; refresh shortly after either way.
        micButton.postDelayed({ render() }, 300)
    }

    private fun tap(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }.start()
    }

    /** Android 13+: lets the "Copiloto is reading" notification with its Stop button show. */
    private fun askForNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        val perm = "android.permission.POST_NOTIFICATIONS"
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("copiloto", MODE_PRIVATE)
        if (prefs.getBoolean("askedNotif", false)) return
        prefs.edit().putBoolean("askedNotif", true).apply()
        requestPermissions(arrayOf(perm), 2)
    }

    private fun hasMic() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(this, MessageListenerService::class.java).flattenToString()
        return enabled.split(":").any { it == me }
    }

    // ---- Small helpers ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    private fun circle(colors: IntArray) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply { shape = GradientDrawable.OVAL }

    private fun ripple(content: GradientDrawable) =
        RippleDrawable(ColorStateList.valueOf(withAlpha(Color.WHITE, 0.25f)), content, null)

    private fun withAlpha(color: Int, a: Float) =
        Color.argb((a * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))
}
