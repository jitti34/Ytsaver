package com.example.ytsaver

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.os.IBinder
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.pm.PackageManager
import android.os.Build
import android.widget.CheckBox
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var input: EditText
    private lateinit var status: TextView
    private val buttons = mutableListOf<Button>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(48, 48, 48, 48)
        input = EditText(this)
        input.hint = "Paste YouTube link"
        box.addView(input)

        val dp = resources.displayMetrics.density
        fun button(label: String, fill: String, textColor: String, action: () -> Unit) {
            val shape = GradientDrawable()
            shape.setColor(Color.parseColor(fill))
            shape.cornerRadius = 14 * dp
            val b = Button(this)
            b.text = label
            b.isAllCaps = false
            b.textSize = 16f
            b.typeface = Typeface.DEFAULT_BOLD
            b.setTextColor(Color.parseColor(textColor))
            b.background = RippleDrawable(
                ColorStateList.valueOf(Color.parseColor("#40888888")), shape, null)
            b.stateListAnimator = null
            b.setOnClickListener { action() }
            val size = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (52 * dp).toInt())
            size.topMargin = (12 * dp).toInt()
            box.addView(b, size)
            buttons.add(b)
        }
        button("\uD83D\uDCCB  Paste link", "#E8F0FE", "#174EA6") { pasteLink() }
        button("\u2B07  Download video", "#D93025", "#FFFFFF") { chooseVideo() }
        button("\uD83C\uDFB5  Download audio", "#202124", "#FFFFFF") { chooseAudio() }
        button("\u21BB  Update engine now", "#F1F3F4", "#3C4043") { updateNow() }

        val auto = CheckBox(this)
        auto.text = "Auto-update engine"
        auto.isChecked = prefs().getBoolean("auto", true)
        auto.setOnCheckedChangeListener { _, on -> prefs().edit().putBoolean("auto", on).apply() }
        box.addView(auto)

        status = TextView(this)
        status.setPadding(0, (8 * dp).toInt(), 0, 0)
        box.addView(status)
        setContentView(box)
        handleShare(intent)
        createChannels()
        prepare()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent) {
        intent.getStringExtra(Intent.EXTRA_TEXT)?.let { input.setText(it) }
    }

    private fun pasteLink() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip ?: return
        if (clip.itemCount > 0) input.setText(clip.getItemAt(0).coerceToText(this))
    }

    private fun busy(on: Boolean) {
        buttons.forEach {
            it.isEnabled = !on
            it.alpha = if (on) 0.45f else 1f
        }
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun show(message: String) = runOnUiThread { status.text = message }

    private fun done(message: String) = runOnUiThread {
        status.text = message
        busy(false)
    }

    /** Unpacks the downloader and updates it, because YouTube changes often. */
    private fun prepare() {
        busy(true)
        status.text = "Preparing (the first time takes a minute)..."
        thread {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                FFmpeg.getInstance().init(applicationContext)
            } catch (e: Exception) {
                show("Could not start: ${e.message}")
                return@thread
            }
            val last = prefs().getLong("updated", 0L)
            val due = System.currentTimeMillis() - last > 12 * 60 * 60 * 1000L
            if (prefs().getBoolean("auto", true) && due) {
                show("Updating engine...")
                done(updateMessage(update()))
            } else {
                done("Ready.\nEngine: " + engine())
            }
        }
    }

    private fun updateNow() {
        busy(true)
        status.text = "Updating engine..."
        thread { done(updateMessage(update())) }
    }

    private fun updateMessage(ok: Boolean): String =
        (if (ok) "Ready." else "Ready. (Update failed: $updateError)") + "\nEngine: " + engine()

    private fun prefs() = getSharedPreferences("settings", MODE_PRIVATE)

    @Volatile private var updateError = ""

    /** Nightly gets YouTube fixes first; stable is the fallback. */
    private fun update(): Boolean {
        for (channel in listOf(YoutubeDL.UpdateChannel.NIGHTLY, YoutubeDL.UpdateChannel.STABLE)) {
            try {
                YoutubeDL.getInstance().updateYoutubeDL(applicationContext, channel)
                prefs().edit().putLong("updated", System.currentTimeMillis()).apply()
                return true
            } catch (e: Exception) {
                // Remember why, then try the next channel
                updateError = e.message?.takeLast(200) ?: e.javaClass.simpleName
            }
        }
        return false
    }

    private fun engine(): String =
        YoutubeDL.getInstance().version(applicationContext) ?: "built-in (old)"

    private fun link(): String? {
        val url = Regex("https://\\S+").find(input.text.toString())?.value
        val host = url?.let { Uri.parse(it).host }
        if (url != null && host != null &&
            (host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com"))
        ) return url
        status.text = "Enter a YouTube link starting with https://"
        return null
    }

    private fun choose(title: String, labels: List<String>, picked: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels.toTypedArray()) { _, i -> picked(i) }
            .show()
    }

    private fun chooseVideo() {
        val url = link() ?: return
        val heights = listOf(0, 2160, 1440, 1080, 720, 480, 360)
        val labels = heights.map { if (it == 0) "Maximum available" else "Up to ${it}p" }
        choose("Video quality", labels) { i ->
            val cap = if (heights[i] == 0) "res" else "res:${heights[i]}"
            download(url, "video/mp4") {
                it.addOption("-f", "bv*+ba/b")
                it.addOption("-S", "$cap,fps,acodec:m4a")
                it.addOption("--merge-output-format", "mp4")
            }
        }
    }

    private fun chooseAudio() {
        val url = link() ?: return
        val labels = listOf("MP3 (320 kbps)", "M4A (best)", "AAC (best)")
        choose("Audio format", labels) { i ->
            val format = listOf("mp3", "m4a", "aac")[i]
            val mime = listOf("audio/mpeg", "audio/mp4", "audio/aac")[i]
            download(url, mime) {
                // AAC source is copied without re-encoding for M4A and AAC.
                it.addOption("-f", if (format == "mp3") "ba/b" else "ba[acodec^=mp4a]/ba/b")
                it.addOption("-x")
                it.addOption("--audio-format", format)
                it.addOption("--audio-quality", if (format == "mp3") "320K" else "0")
            }
        }
    }

    private fun download(url: String, mime: String, settings: (YoutubeDLRequest) -> Unit) {
        busy(true)
        status.text = "Starting..."
        thread {
            val folder = File(cacheDir, "job")
            try {
                folder.deleteRecursively()
                folder.mkdirs()
                var percent = 0
                // Keeps the network open if you switch apps or lock the phone
                startForegroundService(Intent(this, KeepAlive::class.java))
                notifyProgress(0)
                fun attempt(client: String?) {
                    val request = YoutubeDLRequest(url)
                    request.addOption("--no-playlist")
                    request.addOption("--no-mtime")
                    request.addOption("--force-ipv4")
                    request.addOption("--socket-timeout", "30")
                    request.addOption("--retries", "20")
                    request.addOption("--fragment-retries", "20")
                    request.addOption("--extractor-retries", "5")
                    request.addOption("--retry-sleep", "3")
                    request.addOption("-o", folder.path + "/%(title).100B [%(id)s].%(ext)s")
                    if (client != null) {
                        request.addOption("--extractor-args", "youtube:player_client=$client")
                    }
                    settings(request)
                    // Video counts for 0-90%, audio for 90-99%, so the number never goes back
                    var part = 0
                    YoutubeDL.getInstance().execute(request, "job") { progress, _, line ->
                        if (line.startsWith("[download] Destination:")) part++
                        if (progress >= 0) {
                            val p = progress.toInt().coerceIn(0, 100)
                            val total = if (part >= 2) 90 + p * 9 / 100
                                else if (mime.startsWith("video")) p * 90 / 100
                                else p * 99 / 100
                            if (total > percent) {
                                percent = total
                                show("Downloading... $percent%")
                                notifyProgress(percent)
                            }
                        }
                        Unit
                    }
                }
                /** A dropped connection is tried again; the half-done file is continued. */
                fun patient(client: String?) {
                    var tries = 1
                    while (true) {
                        try {
                            return attempt(client)
                        } catch (e: Exception) {
                            if (tries >= 4 || !isNetwork(e)) throw e
                            show("Connection lost. Trying again ($tries of 3)...")
                            Thread.sleep(5000L * tries)
                            tries++
                        }
                    }
                }
                try {
                    patient(null)
                } catch (e: Exception) {
                    if (e.message?.contains("403") != true) throw e
                    show("YouTube blocked it. Updating and trying again...")
                    if (prefs().getBoolean("auto", true)) update()
                    folder.deleteRecursively()
                    folder.mkdirs()
                    patient("default,web_safari")
                }
                val file = folder.listFiles()?.maxByOrNull { it.length() }
                    ?: throw Exception("No file was created")
                show("Saving...")
                val saved = publish(file, mime)
                notifyResult("Download complete", file.name, saved, mime)
                done("Saved in Downloads: ${file.name}")
            } catch (e: Exception) {
                notifyResult("Download failed", "Open the app to see why", null, mime)
                val reason = if (isNetwork(e))
                    "No internet connection to YouTube. Check Wi-Fi or mobile data, turn off VPN, " +
                        "Private DNS or ad blocker, then try again."
                else e.message?.takeLast(400)
                done("Failed: $reason\nEngine: ${engine()}")
            } finally {
                stopService(Intent(this, KeepAlive::class.java))
                folder.deleteRecursively()
            }
        }
    }

    private fun isNetwork(e: Exception): Boolean {
        val text = e.message.orEmpty().lowercase()
        return listOf(
            "no address associated", "name or service not known", "failed to resolve", "errno 7",
            "timed out", "network is unreachable", "connection reset", "connection aborted"
        ).any { it in text }
    }

    /** Copies the finished file into the phone's Downloads folder. */
    private fun publish(file: File, mime: String): Uri {
        val values = ContentValues()
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        values.put(MediaStore.MediaColumns.IS_PENDING, 1)
        val target = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw Exception("Could not create the file")
        try {
            contentResolver.openOutputStream(target)!!.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            contentResolver.update(target, values, null, null)
            return target
        } catch (e: Exception) {
            contentResolver.delete(target, null, null)
            throw e
        }
    }

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("progress", "Download progress", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(
            NotificationChannel("result", "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT))
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun notifyProgress(percent: Int) {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, "progress")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading")
            .setContentText("$percent%")
            .setProgress(100, percent, false)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(1, note)
    }

    private fun notifyResult(title: String, text: String, file: Uri?, mime: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.cancel(1)
        val builder = Notification.Builder(this, "result")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
        val id = (System.currentTimeMillis() % 100000).toInt() + 2
        if (file != null) {
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(file, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            builder.setContentIntent(
                PendingIntent.getActivity(this, id, view, PendingIntent.FLAG_IMMUTABLE))
        }
        manager.notify(id, builder.build())
    }
}

/** Only here so Android does not cut the app's network while it is in the background. */
class KeepAlive : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("progress", "Download progress", NotificationManager.IMPORTANCE_LOW))
        val note = Notification.Builder(this as Context, "progress")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading")
            .setOngoing(true)
            .build()
        startForeground(1, note)
        return START_NOT_STICKY
    }
}
