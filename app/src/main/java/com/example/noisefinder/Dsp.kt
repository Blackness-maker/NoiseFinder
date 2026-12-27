package com.example.noisefinder

import kotlin.math.*

const val RATE = 44100
const val N = 4096

class Biquad(private val high: Boolean, private val q: Double) {
    private var b0 = 0.0; private var b1 = 0.0; private var b2 = 0.0
    private var a1 = 0.0; private var a2 = 0.0
    private var z1 = 0.0; private var z2 = 0.0
    fun set(f: Double) {
        val w = 2 * PI * f / RATE
        val c = cos(w); val al = sin(w) / (2 * q); val a0 = 1 + al
        b0 = (if (high) 1 + c else 1 - c) / 2 / a0
        b1 = (if (high) -(1 + c) else 1 - c) / a0
        b2 = b0
        a1 = -2 * c / a0; a2 = (1 - al) / a0
    }
    fun run(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
}

/** Полосовой фильтр: ВЧ и НЧ Баттерворта 4-го порядка */
class BandPass {
    private val hp = arrayOf(Biquad(true, 0.541), Biquad(true, 1.307))
    private val lp = arrayOf(Biquad(false, 0.541), Biquad(false, 1.307))
    fun process(x: ShortArray, lo: Double, hi: Double): DoubleArray {
        hp.forEach { it.set(lo) }; lp.forEach { it.set(hi) }
        return DoubleArray(x.size) { i ->
            var v = x[i] / 32768.0
            for (f in hp) v = f.run(v)
            for (f in lp) v = f.run(v)
            v
        }
    }
}

/** Спектр в дБ (БПФ, окно Ханна) */
fun spectrum(x: ShortArray): FloatArray {
    val re = DoubleArray(N) { if (it < x.size) x[it] / 32768.0 * (0.5 - 0.5 * cos(2 * PI * it / N)) else 0.0 }
    val im = DoubleArray(N)
    var j = 0
    for (i in 1 until N) {
        var bit = N shr 1
        while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
        j = j or bit
        if (i < j) re[i] = re[j].also { re[j] = re[i] }
    }
    var len = 2
    while (len <= N) {
        for (s in 0 until N step len) for (k in 0 until len / 2) {
            val a = -2 * PI * k / len
            val p = s + k; val r = p + len / 2
            val tr = re[r] * cos(a) - im[r] * sin(a)
            val ti = re[r] * sin(a) + im[r] * cos(a)
            re[r] = re[p] - tr; im[r] = im[p] - ti
            re[p] += tr; im[p] += ti
        }
        len *= 2
    }
    return FloatArray(N / 2) { (20 * log10(hypot(re[it], im[it]) / (N / 4) + 1e-9)).toFloat() }
}
