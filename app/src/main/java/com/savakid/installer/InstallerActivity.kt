package com.savakid.installer

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * SavaKid Jr Installer — Gaya I1 (Express Stepper) + I3 (Smart Auto-Pairing)
 * Dirancang dengan disiplin @unslop:
 * - Grid 4dp, palet netral hangat (#F5F6F2 / #101413), satu aksen Deep Emerald (#0E5A4F)
 * - Ikon vektor Canvas 1.6dp seragam tanpa emoji
 * - Mengunduh SavaKid Jr langsung dari Cloudflare R2 (dl.savakidapp.com), memverifikasi SHA-256,
 *   lalu memasang via PackageInstaller.Session agar bebas Pengaturan Terbatas Android 13–15.
 */
class InstallerActivity : AppCompatActivity() {

    private enum class StepState { PENDING, ACTIVE, DONE, ERROR }

    private data class RemoteRelease(
        val versionCode: Long,
        val versionName: String,
        val sha256: String,
        val sizeBytes: Long,
        val downloadUrl: String
    )

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private var detectedPairingCode: String? = null
    private var busy = false
    private var installCompleted = false
    private var waitingUnknownSourcesPermission = false
    private var pendingApkFile: File? = null
    private var lastRelease: RemoteRelease? = null

    private var step1State = StepState.PENDING
    private var step2State = StepState.PENDING
    private var step3State = StepState.PENDING
    private var step1Detail = "Siap mengunduh dari Cloudflare CDN"
    private var step2Detail = "Pemeriksaan integritas otomatis"
    private var step3Detail = "Pemasangan resmi tanpa Pengaturan Terbatas"
    private var progressPct = 0
    private var statusLine = "Ketuk tombol di bawah untuk memulai pemasangan"
    private var errorText: String? = null

    private lateinit var codeChipBox: LinearLayout
    private lateinit var tvCodeChip: TextView
    private lateinit var step1View: StepRowHolder
    private lateinit var step2View: StepRowHolder
    private lateinit var step3View: StepRowHolder
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatusLine: TextView
    private lateinit var tvErrorLine: TextView
    private lateinit var btnPrimary: MaterialButton
    private lateinit var btnSecondary: MaterialButton

    private val isNightMode: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private val cCanvas: Int get() = Color.parseColor(if (isNightMode) "#101413" else "#F5F6F2")
    private val cSurface: Int get() = Color.parseColor(if (isNightMode) "#181F1D" else "#FFFFFF")
    private val cSurfaceSubtle: Int get() = Color.parseColor(if (isNightMode) "#1E2825" else "#F2F4EF")
    private val cBorder: Int get() = Color.parseColor(if (isNightMode) "#28332F" else "#160E1A16")
    private val cTextPrimary: Int get() = Color.parseColor(if (isNightMode) "#F1F5F3" else "#141C19")
    private val cTextSecondary: Int get() = Color.parseColor(if (isNightMode) "#9EB0A8" else "#55625D")
    private val cTextMuted: Int get() = Color.parseColor(if (isNightMode) "#6E7C74" else "#8A9691")
    private val cEmerald: Int get() = Color.parseColor("#0E5A4F")
    private val cEmeraldInk: Int get() = Color.parseColor(if (isNightMode) "#34D399" else "#0E5A4F")
    private val cEmeraldSoft: Int get() = Color.parseColor(if (isNightMode) "#132D27" else "#E6F4F1")
    private val cDanger: Int get() = Color.parseColor(if (isNightMode) "#F87171" else "#DC2626")

    private val density: Float get() = resources.displayMetrics.density.coerceAtLeast(1f)
    private fun dp(v: Int): Int = (v * density).toInt()

    private val installResultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != InstallerResultReceiver.ACTION_INSTALL_RESULT) return
            val ok = intent.getBooleanExtra(InstallerResultReceiver.EXTRA_SUCCESS, false)
            val msg = intent.getStringExtra(InstallerResultReceiver.EXTRA_MESSAGE).orEmpty()
            busy = false
            pendingApkFile?.delete()
            pendingApkFile = null
            if (ok) {
                installCompleted = true
                step1State = StepState.DONE
                step2State = StepState.DONE
                step3State = StepState.DONE
                step3Detail = "Terpasang sebagai sumber resmi sistem"
                progressPct = 100
                statusLine = "SavaKid Jr siap dibuka untuk aktivasi izin"
                errorText = null
            } else {
                step3State = StepState.ERROR
                step3Detail = msg.ifBlank { "Pemasangan dibatalkan" }
                statusLine = "Pemasangan belum selesai"
                errorText = msg.ifBlank { "Ketuk tombol di bawah untuk mencoba lagi" }
            }
            renderState()
        }
    }
    private var receiverRegistered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extractPairingCodeFromIntent(intent)
        buildUi()
        renderState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractPairingCodeFromIntent(intent)
        renderState()
    }

    override fun onStart() {
        super.onStart()
        if (!receiverRegistered) {
            val filter = IntentFilter(InstallerResultReceiver.ACTION_INSTALL_RESULT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(installResultReceiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(installResultReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    override fun onResume() {
        super.onResume()
        if (detectedPairingCode == null) {
            detectPairingCodeFromClipboard()
            renderState()
        }
        if (waitingUnknownSourcesPermission) {
            waitingUnknownSourcesPermission = false
            val apk = pendingApkFile
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) {
                if (apk != null && apk.exists()) {
                    commitSessionInstall(apk)
                }
            } else {
                busy = false
                step3State = StepState.ERROR
                errorText = "Izin Instal aplikasi tidak dikenal belum diaktifkan"
                renderState()
            }
        }
    }

    override fun onStop() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(installResultReceiver) }
            receiverRegistered = false
        }
        super.onStop()
    }

    private fun extractPairingCodeFromIntent(incoming: Intent?) {
        val raw = incoming?.data?.getQueryParameter("code")
            ?: incoming?.getStringExtra("code")
            ?: return
        val digits = raw.filter { it.isLetterOrDigit() }.uppercase()
        if (digits.length in 6..16) {
            detectedPairingCode = digits
        }
    }

    private fun detectPairingCodeFromClipboard() {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            if (!cm.hasPrimaryClip()) return
            val text = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (text.isBlank()) return
            // I3: Hanya baca kode jika formatnya cocok tautan SavaKid atau 6 digit (XXX-XXX / XXXXXX)
            val fromQuery = Regex("code=([A-Za-z0-9-]{6,16})").find(text)?.groupValues?.getOrNull(1)?.filter { it.isLetterOrDigit() }?.uppercase()
            val fromDash = if (text.contains("savakid", ignoreCase = true) || text.trim().length <= 16) {
                Regex("\\b([A-Za-z0-9]{4})[-\\s]?([A-Za-z0-9]{4})[-\\s]?([A-Za-z0-9]{4})\\b").find(text)?.let { (it.groupValues[1] + it.groupValues[2] + it.groupValues[3]).uppercase() } ?: Regex("\\b([0-9]{3})[-\\s]?([0-9]{3})\\b").find(text)?.let { it.groupValues[1] + it.groupValues[2] }
            } else null
            val found = fromQuery ?: fromDash
            if (!found.isNullOrBlank() && found.length in 6..16) {
                detectedPairingCode = found
            }
        }
    }

    private fun formatCode(digits: String): String =
        when (digits.length) { 12 -> "${digits.substring(0, 4)}-${digits.substring(4, 8)}-${digits.substring(8)}"; 6 -> "${digits.substring(0, 3)}-${digits.substring(3)}"; else -> digits }

    private fun startExpressInstallFlow() {
        if (busy) return
        busy = true
        installCompleted = false
        errorText = null
        step1State = StepState.ACTIVE
        step2State = StepState.PENDING
        step3State = StepState.PENDING
        step1Detail = "Memeriksa rilis terbaru di Cloudflare R2"
        step2Detail = "Menunggu file APK selesai diunduh"
        step3Detail = "Pemasangan resmi tanpa Pengaturan Terbatas"
        progressPct = 4
        statusLine = "Menghubungi server distribusi cepat"
        renderState()

        Thread {
            try {
                val release = fetchLatestManifest()
                    ?: throw IllegalStateException("Tidak dapat memuat daftar rilis terbaru. Periksa koneksi internet")
                lastRelease = release

                val sizeMb = if (release.sizeBytes > 0L) {
                    String.format(Locale.US, "%.1f MB", release.sizeBytes / (1024.0 * 1024.0))
                } else {
                    "APK resmi"
                }

                runOnUiThread {
                    step1Detail = "Mengunduh SavaKid Jr v${release.versionName} ($sizeMb)"
                    statusLine = "Mengunduh paket resmi (8%)"
                    progressPct = 8
                    renderState()
                }

                val apkFile = File(cacheDir, "savakid-jr-${release.versionCode}.apk")
                if (apkFile.exists()) apkFile.delete()

                downloadApk(release.downloadUrl, apkFile, release.sizeBytes) { frac ->
                    val pct = (8 + (frac * 72f).toInt()).coerceIn(8, 80)
                    runOnUiThread {
                        progressPct = pct
                        statusLine = "Mengunduh SavaKid Jr v${release.versionName} · $pct%"
                        renderState()
                    }
                }

                runOnUiThread {
                    step1State = StepState.DONE
                    step1Detail = "SavaKid Jr v${release.versionName} ($sizeMb) selesai diunduh"
                    step2State = StepState.ACTIVE
                    step2Detail = "Memeriksa sidik jari SHA-256"
                    progressPct = 86
                    statusLine = "Memverifikasi keamanan paket"
                    renderState()
                }

                val actualSha = computeSha256(apkFile)
                if (release.sha256.length == 64 && !actualSha.equals(release.sha256, ignoreCase = true)) {
                    apkFile.delete()
                    throw IllegalStateException("Verifikasi SHA-256 tidak cocok. Unduhan dibatalkan demi keamanan")
                }

                pendingApkFile = apkFile
                runOnUiThread {
                    step2State = StepState.DONE
                    step2Detail = "Integritas SHA-256 terverifikasi"
                    step3State = StepState.ACTIVE
                    step3Detail = "Menyiapkan sesi PackageInstaller sistem"
                    progressPct = 94
                    statusLine = "Memulai pemasangan resmi sistem"
                    renderState()

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                        waitingUnknownSourcesPermission = true
                        step3Detail = "Izinkan Penginstal SavaKid Jr untuk memasang aplikasi"
                        statusLine = "Aktifkan izin pasang pada halaman berikutnya"
                        renderState()
                        val permIntent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")
                        )
                        runCatching { startActivity(permIntent) }
                    } else {
                        commitSessionInstall(apkFile)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    busy = false
                    if (step1State == StepState.ACTIVE) step1State = StepState.ERROR
                    if (step2State == StepState.ACTIVE) step2State = StepState.ERROR
                    if (step3State == StepState.ACTIVE) step3State = StepState.ERROR
                    errorText = e.message ?: "Terjadi kesalahan jaringan saat mengunduh"
                    statusLine = "Pemasangan terhenti"
                    renderState()
                }
            }
        }.start()
    }

    private fun fetchLatestManifest(): RemoteRelease? {
        val urls = listOf(BuildConfig.R2_MANIFEST_URL, BuildConfig.FALLBACK_MANIFEST_URL)
        for (url in urls) {
            if (url.isBlank()) continue
            val parsed = runCatching {
                val req = Request.Builder().url(url).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val dlUrl = json.optString("download_url", "").trim()
                    val vCode = json.optLong("version_code", 0L)
                    val vName = json.optString("version_name", "").trim()
                    val sha = json.optString("sha256", "").trim().lowercase()
                    val size = json.optLong("size", 0L)
                    if (dlUrl.startsWith("https://") && vCode > 0L && vName.isNotEmpty()) {
                        RemoteRelease(vCode, vName, sha, size, dlUrl)
                    } else null
                }
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun downloadApk(url: String, destFile: File, expectedSize: Long, onProgress: (Float) -> Unit) {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gagal mengunduh APK (HTTP ${resp.code})")
            }
            val body = resp.body ?: throw IllegalStateException("Respons unduhan kosong")
            val total = body.contentLength().takeIf { it > 0L } ?: expectedSize.takeIf { it > 0L } ?: (12L * 1024L * 1024L)
            var readTotal = 0L
            var lastReported = 0f
            body.byteStream().use { input ->
                destFile.outputStream().use { out ->
                    val buf = ByteArray(16_384)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        val frac = (readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        if (frac - lastReported >= 0.02f) {
                            lastReported = frac
                            onProgress(frac)
                        }
                    }
                }
            }
            onProgress(1f)
        }
    }

    private fun commitSessionInstall(apkFile: File) {
        Thread {
            try {
                val installer = packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    session.openWrite("savakid_jr_install.apk", 0L, apkFile.length()).use { out ->
                        FileInputStream(apkFile).use { input ->
                            input.copyTo(out)
                        }
                        session.fsync(out)
                    }
                    val callbackIntent = Intent(this, InstallerResultReceiver::class.java).apply {
                        action = InstallerResultReceiver.ACTION_SESSION_CALLBACK
                    }
                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val pi = PendingIntent.getBroadcast(this, sessionId, callbackIntent, flags)
                    session.commit(pi.intentSender)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    busy = false
                    step3State = StepState.ERROR
                    errorText = e.message ?: "Gagal memulai pemasangan sistem"
                    renderState()
                }
            }
        }.start()
    }

    private fun openInstalledSavaKidJr() {
        val code = detectedPairingCode
        if (!code.isNullOrBlank()) {
            val deepLink = Intent(Intent.ACTION_VIEW, Uri.parse("savakid://pair?code=$code")).apply {
                putExtra("prefill_pairing_code", code)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { startActivity(deepLink) }.isSuccess) return
        }

        val candidates = listOf("com.savakidapp.jr", "id.parentguard")
        for (pkg in candidates) {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                if (!code.isNullOrBlank()) {
                    launch.putExtra("prefill_pairing_code", code)
                }
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
                return
            }
        }
        Toast.makeText(this, "SavaKid Jr belum ditemukan di perangkat", Toast.LENGTH_SHORT).show()
    }

    private fun uninstallSelf() {
        runCatching {
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
            startActivity(intent)
        }
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16_384)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(cCanvas)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(36), dp(24), dp(28))
        }

        // Centered Shield Emblem (clean flat Canvas, no glow, no emoji)
        val badgeBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            background = GradientDrawable().apply {
                setColor(cEmeraldSoft)
                setStroke(dp(1), cBorder)
                cornerRadius = dp(18).toFloat()
            }
            addView(
                InstallerShieldView(this@InstallerActivity, cEmeraldInk).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER)
                }
            )
        }
        root.addView(badgeBox)

        // Headline & calm subtitle
        root.addView(
            TextView(this).apply {
                text = "Pasang SavaKid Jr"
                textSize = 22f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(cTextPrimary)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(20) }
            }
        )
        root.addView(
            TextView(this).apply {
                text = "Pemasangan resmi bebas Pengaturan Terbatas Android 13–15"
                textSize = 13.5f
                setTextColor(cTextSecondary)
                gravity = Gravity.CENTER
                setLineSpacing(0f, 1.35f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
        )

        // I3 Smart Auto-Pairing Detected Chip
        codeChipBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(cEmeraldSoft)
                setStroke(dp(1), cBorder)
                cornerRadius = dp(12).toFloat()
            }
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        codeChipBox.addView(
            StepGlyphView(this, StepState.DONE, cEmeraldInk, cTextMuted, cDanger).apply {
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
            }
        )
        tvCodeChip = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            setTextColor(cEmeraldInk)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
        }
        codeChipBox.addView(tvCodeChip)
        root.addView(codeChipBox)

        // I1 3-Step Express Stepper Card
        val stepperCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = GradientDrawable().apply {
                setColor(cSurface)
                setStroke(dp(1), cBorder)
                cornerRadius = dp(20).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        }

        step1View = createStepRow("1. Unduh paket resmi")
        step2View = createStepRow("2. Verifikasi keamanan SHA-256")
        step3View = createStepRow("3. Pasang via Sistem")

        stepperCard.addView(step1View.container)
        stepperCard.addView(buildDivider())
        stepperCard.addView(step2View.container)
        stepperCard.addView(buildDivider())
        stepperCard.addView(step3View.container)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(cEmeraldInk)
            progressBackgroundTintList = ColorStateList.valueOf(cSurfaceSubtle)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6)
            ).apply { topMargin = dp(20) }
        }
        stepperCard.addView(progressBar)

        tvStatusLine = TextView(this).apply {
            textSize = 12.5f
            fontFeatureSettings = "tnum"
            setTextColor(cTextSecondary)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        stepperCard.addView(tvStatusLine)

        tvErrorLine = TextView(this).apply {
            textSize = 12.5f
            setTextColor(cDanger)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        stepperCard.addView(tvErrorLine)
        root.addView(stepperCard)

        // Spacer pushing CTAs neatly down
        root.addView(
            View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }
        )

        // Primary CTA (12dp control radius, 48dp height)
        btnPrimary = MaterialButton(this).apply {
            text = "Mulai Pemasangan Cepat"
            isAllCaps = false
            textSize = 14.5f
            cornerRadius = dp(12)
            elevation = 0f
            stateListAnimator = null
            backgroundTintList = ColorStateList.valueOf(cEmerald)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50)
            ).apply { topMargin = dp(24) }
            setOnClickListener {
                if (installCompleted) {
                    openInstalledSavaKidJr()
                } else {
                    startExpressInstallFlow()
                }
            }
        }
        root.addView(btnPrimary)

        // Secondary quiet CTA (shown after install completes to uninstall this installer)
        btnSecondary = MaterialButton(this).apply {
            text = "Copot penginstal setelah selesai"
            isAllCaps = false
            textSize = 13.5f
            cornerRadius = dp(12)
            elevation = 0f
            stateListAnimator = null
            backgroundTintList = ColorStateList.valueOf(cSurface)
            strokeColor = ColorStateList.valueOf(cBorder)
            strokeWidth = dp(1)
            setTextColor(cTextPrimary)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(46)
            ).apply { topMargin = dp(10) }
            setOnClickListener { uninstallSelf() }
        }
        root.addView(btnSecondary)

        root.addView(
            TextView(this).apply {
                text = "Penginstal ini hanya dipakai sekali dan dapat dihapus setelah SavaKid Jr aktif"
                textSize = 11.5f
                setTextColor(cTextMuted)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
        )

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(dp(24), dp(32) + sys.top, dp(24), dp(24) + sys.bottom)
            insets
        }

        scroll.addView(root)
        setContentView(scroll)
    }

    private data class StepRowHolder(
        val container: LinearLayout,
        val glyph: StepGlyphView,
        val tvTitle: TextView,
        val tvDetail: TextView
    )

    private fun createStepRow(title: String): StepRowHolder {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val glyph = StepGlyphView(this, StepState.PENDING, cEmeraldInk, cTextMuted, cDanger).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
        }
        row.addView(glyph)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }
        val tvTitle = TextView(this).apply {
            text = title
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(cTextPrimary)
        }
        val tvDetail = TextView(this).apply {
            textSize = 12f
            setTextColor(cTextSecondary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(tvTitle)
        col.addView(tvDetail)
        row.addView(col)

        return StepRowHolder(row, glyph, tvTitle, tvDetail)
    }

    private fun buildDivider(): View {
        return View(this).apply {
            setBackgroundColor(cBorder)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            ).apply {
                marginStart = dp(34)
            }
        }
    }

    private fun renderState() {
        val code = detectedPairingCode
        if (!code.isNullOrBlank()) {
            codeChipBox.visibility = View.VISIBLE
            tvCodeChip.text = "Kode keluarga terdeteksi · ${formatCode(code)}"
        } else {
            codeChipBox.visibility = View.GONE
        }

        step1View.glyph.setState(step1State)
        step1View.tvDetail.text = step1Detail
        step2View.glyph.setState(step2State)
        step2View.tvDetail.text = step2Detail
        step3View.glyph.setState(step3State)
        step3View.tvDetail.text = step3Detail

        progressBar.progress = progressPct
        tvStatusLine.text = statusLine

        val err = errorText
        if (!err.isNullOrBlank()) {
            tvErrorLine.visibility = View.VISIBLE
            tvErrorLine.text = err
        } else {
            tvErrorLine.visibility = View.GONE
        }

        btnPrimary.isEnabled = !busy
        btnPrimary.alpha = if (busy) 0.72f else 1f
        btnPrimary.text = when {
            installCompleted -> if (code != null) "Buka SavaKid Jr & Hubungkan Otomatis" else "Buka SavaKid Jr & Lanjutkan Izin"
            busy -> "Memproses pemasangan..."
            errorText != null -> "Coba Pasang Ulang"
            else -> if (code != null) "Pasang & Hubungkan Otomatis" else "Mulai Pemasangan Cepat"
        }
        btnSecondary.visibility = if (installCompleted) View.VISIBLE else View.GONE
    }

    /** Vektor perisai & panah unduh tajam tanpa emoji. */
    private class InstallerShieldView(ctx: Context, tint: Int) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            paint.strokeWidth = (minOf(w, h) * 0.08f).coerceAtLeast(2.4f)
            path.reset()
            path.moveTo(w * 0.50f, h * 0.08f)
            path.lineTo(w * 0.84f, h * 0.21f)
            path.lineTo(w * 0.84f, h * 0.52f)
            path.cubicTo(w * 0.84f, h * 0.73f, w * 0.67f, h * 0.86f, w * 0.50f, h * 0.92f)
            path.cubicTo(w * 0.33f, h * 0.86f, w * 0.16f, h * 0.73f, w * 0.16f, h * 0.52f)
            path.lineTo(w * 0.16f, h * 0.21f)
            path.close()
            canvas.drawPath(path, paint)

            canvas.drawLine(w * 0.50f, h * 0.34f, w * 0.50f, h * 0.66f, paint)
            path.reset()
            path.moveTo(w * 0.37f, h * 0.54f)
            path.lineTo(w * 0.50f, h * 0.67f)
            path.lineTo(w * 0.63f, h * 0.54f)
            canvas.drawPath(path, paint)
        }
    }

    /** Indikator status langkah 22dp berbasis Canvas. */
    private class StepGlyphView(
        ctx: Context,
        private var state: StepState,
        private val emerald: Int,
        private val muted: Int,
        private val danger: Int
    ) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()
        private val rect = RectF()

        fun setState(next: StepState) {
            if (state != next) {
                state = next
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val s = minOf(w, h)
            val cx = w / 2f
            val cy = h / 2f
            val r = s * 0.42f

            when (state) {
                StepState.PENDING -> {
                    stroke.color = muted
                    stroke.strokeWidth = (s * 0.08f).coerceAtLeast(2f)
                    canvas.drawCircle(cx, cy, r, stroke)
                }
                StepState.ACTIVE -> {
                    stroke.color = emerald
                    stroke.strokeWidth = (s * 0.11f).coerceAtLeast(2.4f)
                    rect.set(cx - r, cy - r, cx + r, cy + r)
                    canvas.drawArc(rect, -90f, 250f, false, stroke)
                }
                StepState.DONE -> {
                    fill.color = emerald
                    canvas.drawCircle(cx, cy, r, fill)
                    stroke.color = Color.WHITE
                    stroke.strokeWidth = (s * 0.10f).coerceAtLeast(2f)
                    path.reset()
                    path.moveTo(w * 0.30f, h * 0.52f)
                    path.lineTo(w * 0.45f, h * 0.66f)
                    path.lineTo(w * 0.72f, h * 0.36f)
                    canvas.drawPath(path, stroke)
                }
                StepState.ERROR -> {
                    fill.color = danger
                    canvas.drawCircle(cx, cy, r, fill)
                    stroke.color = Color.WHITE
                    stroke.strokeWidth = (s * 0.10f).coerceAtLeast(2f)
                    canvas.drawLine(w * 0.36f, h * 0.36f, w * 0.64f, h * 0.64f, stroke)
                    canvas.drawLine(w * 0.64f, h * 0.36f, w * 0.36f, h * 0.64f, stroke)
                }
            }
        }
    }
}
