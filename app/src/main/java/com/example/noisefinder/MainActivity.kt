package com.example.noisefinder

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.media.*
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.*
import kotlin.concurrent.thread
import kotlin.math.*

fun freq(p: Int) = 20.0 * 800.0.pow(p / 1000.0)   // 20 Гц … 16 кГц, лог. шкала

class SpectrumView(c: Context) : View(c) {
    var data = FloatArray(N / 2) { -120f }
    var lo = 20.0; var hi = 16000.0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun px(f: Double) = (ln(f / 20) / ln(800.0) * width).toFloat()
    override fun onDraw(c: Canvas) {
        p.color = Color.rgb(70, 55, 20)
        c.drawRect(px(lo), 0f, px(hi), height.toFloat(), p)
        p.strokeWidth = 3f
        for (x in 0 until width) {
            val a = (freq(x * 1000 / width) * N / RATE).toInt().coerceIn(0, N / 2 - 1)
            val b = (freq((x + 1) * 1000 / width) * N / RATE).toInt().coerceIn(a, N / 2 - 1)
            var m = -120f
            for (i in a..b) m = max(m, data[i])
            p.color = if (x >= px(lo) && x <= px(hi)) Color.rgb(255, 190, 40) else Color.GRAY
            c.drawLine(x.toFloat(), height.toFloat(), x.toFloat(), height * (-m / 110f).coerceIn(0f, 1f), p)
        }
        p.color = Color.WHITE; p.textSize = 28f
        for ((f, t) in listOf(50.0 to "50", 200.0 to "200", 1000.0 to "1к", 5000.0 to "5к"))
            c.drawText(t, px(f), 30f, p)
    }
}

class MainActivity : Activity() {
    @Volatile private var running = false
    @Volatile private var lo = 20.0
    @Volatile private var hi = 16000.0
    @Volatile private var gain = 1.0
    @Volatile private var phones = false
    private var worker: Thread? = null
    private val record = ArrayList<ShortArray>()

    private lateinit var spec: SpectrumView
    private lateinit var level: TextView
    private lateinit var bar: ProgressBar
    private lateinit var status: TextView
    private var peak = -120.0

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        fun text(s: String, size: Float = 15f) = TextView(this).also { it.text = s; it.textSize = size; root.addView(it) }
        fun button(s: String, act: () -> Unit) = Button(this).also { it.text = s; it.setOnClickListener { act() }; root.addView(it) }
        fun slider(start: Int, max: Int, label: (Int) -> String, set: (Int) -> Unit) {
            val t = text(label(start))
            root.addView(SeekBar(this).apply {
                this.max = max; progress = start
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, v: Int, u: Boolean) {
                        set(v); t.text = label(v); peak = -120.0
                        spec.lo = lo; spec.hi = hi; spec.invalidate()
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            })
        }
        status = text("Запишите звук с шумом (до 60 с)")
        spec = SpectrumView(this); root.addView(spec, LinearLayout.LayoutParams(-1, 360))
        level = text("— дБ", 36f)
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 80 }
        root.addView(bar, LinearLayout.LayoutParams(-1, 50))
        slider(0, 1000, { "Нижняя граница: ${freq(it).toInt()} Гц" }) { lo = freq(it); hi = max(hi, lo) }
        slider(1000, 1000, { "Верхняя граница: ${freq(it).toInt()} Гц" }) { hi = freq(it) }
        slider(0, 30, { "Усиление прослушивания: +$it дБ" }) { gain = 10.0.pow(it / 20.0) }
        root.addView(CheckBox(this).apply {
            text = "Слушать в проводных наушниках при поиске"
            setOnCheckedChangeListener { _, v -> phones = v }
        })
        button("● Записать") { start(1) }
        button("▶ Слушать запись с фильтром") { start(2) }
        button("🔍 Поиск в реальном времени") { start(3) }
        button("■ Стоп") { stop() }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun stop() { running = false; worker?.join(); worker = null }
    override fun onPause() { super.onPause(); stop() }

    private fun start(mode: Int) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        stop()
        if (mode == 2 && record.isEmpty()) { status.text = "Сначала сделайте запись"; return }
        peak = -120.0; running = true
        status.text = listOf("Идёт запись…", "Воспроизведение по кругу", "Поиск: ведите телефоном вдоль источников")[mode - 1]
        worker = thread { audio(mode) }
    }

    @SuppressLint("MissingPermission")
    private fun audio(mode: Int) {
        val fmt = AudioFormat.ENCODING_PCM_16BIT
        val mic = if (mode == 2) null else AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, fmt,
            max(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, fmt), N * 2))
        val out = if (mode == 1) null else AudioTrack.Builder()
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(fmt)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(max(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, fmt), N * 2))
            .build()
        val filter = BandPass()
        var i = 0
        try {
            mic?.startRecording(); out?.play()
            if (mode == 1) record.clear()
            while (running) {
                val x = if (mic == null) record[i++ % record.size] else ShortArray(N).also {
                    if (mic.read(it, 0, N) < 0) error("микрофон недоступен")
                }
                if (mode == 1) {
                    record.add(x)
                    if (record.size >= 60 * RATE / N) running = false
                }
                val y = filter.process(x, lo, min(hi, 16000.0))
                val db = 10 * log10(y.sumOf { it * it } / y.size + 1e-12)
                if (mode == 2 || (mode == 3 && phones))
                    out?.write(ShortArray(N) { (y[it] * gain * 32767).coerceIn(-32768.0, 32767.0).toInt().toShort() }, 0, N)
                val s = spectrum(x)
                runOnUiThread {
                    peak = max(peak, db)
                    level.text = "%.1f дБ   макс %.1f".format(db, peak)
                    bar.progress = (db + 80).toInt().coerceIn(0, 80)
                    spec.data = s; spec.invalidate()
                }
            }
        } catch (e: Exception) {
            runOnUiThread { status.text = "Ошибка: ${e.message}" }
        } finally {
            running = false
            mic?.release(); out?.release()
            runOnUiThread { if (mode == 1) status.text = "Запись готова. Подберите полосу ползунками" }
        }
    }
}
