package com.kataklik.notebloc

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Pengenal suara Google (SpeechRecognizer) dengan hasil sementara (live): teks muncul saat kamu bicara.
 * Satu kali mendengarkan = satu kalimat. [onIdle]: 0 = selesai normal, -1 = pengenal suara tidak ada, selain itu kode SpeechRecognizer.ERROR_*.
 */
class VoiceInput(private val ctx: Context) {
    var lang: String = "id-ID"
    var onText: (String, Boolean) -> Unit = { _, _ -> }
    var onIdle: (Int) -> Unit = {}
    var onState: (Boolean) -> Unit = {}

    private var rec: SpeechRecognizer? = null
    private val h = Handler(Looper.getMainLooper())

    private fun first(b: Bundle?): String? =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

    fun start() {
        stop()
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { onState(false); onIdle(-1); return }
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) { first(partialResults)?.let { onText(it, false) } }
            override fun onResults(results: Bundle?) {
                first(results)?.let { onText(it, true) }
                onState(false); onIdle(0)
            }
            override fun onError(error: Int) { onState(false); onIdle(error) }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        }
        onState(true)
        r.startListening(i)
    }

    /** Mulai lagi setelah jeda singkat (dipakai saat tidak ada suara terdeteksi). */
    fun startDelayed(ms: Long) {
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ start() }, ms)
    }

    fun stop() {
        h.removeCallbacksAndMessages(null)
        rec?.let { runCatching { it.cancel() }; runCatching { it.destroy() } }
        rec = null
    }
}
