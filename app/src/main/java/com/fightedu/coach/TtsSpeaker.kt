package com.fightedu.coach

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Ses kayıtları yokken cihazın konuşma motoru. Motor hazır olana kadar gelen cümleler bekletilir (ilk anons
 * kaybolmaz); cümleler sıraya eklenir, yalnızca yeni adımda kuyruk temizlenir.
 */
class TtsSpeaker(context: Context, private val focus: AudioFocus) {
    // motor geri çağrıları ayrı iş parçacığından gelir
    @Volatile private var ready = false
    private val pending = mutableListOf<String>()
    @Volatile private var lastId = ""
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            val r = tts.setLanguage(Locale.forLanguageTag("tr-TR"))
            ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
            if (ready) {
                tts.setSpeechRate(1.05f)
                tts.setAudioAttributes(AudioFocus.SPEECH)
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == lastId) focus.release(this@TtsSpeaker)
                    }

                    // hata olursa da odak bırakılır; yoksa kullanıcının müziği kısık kalır
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = onDone(utteranceId)

                    override fun onError(utteranceId: String?, errorCode: Int) = onDone(utteranceId)
                })
                val queued = synchronized(pending) { pending.toList().also { pending.clear() } }
                speak(queued, flush = true)
            }
        }
    }

    val isSpeaking: Boolean get() = ready && tts.isSpeaking

    fun speak(texts: List<String>, flush: Boolean) {
        if (texts.isEmpty()) return
        if (!ready) {
            // motor hiç hazır olmazsa (Türkçe ses yok) liste sınırsız büyümesin: yalnızca son cümleler tutulur
            synchronized(pending) {
                if (flush) pending.clear()
                pending += texts
                if (pending.size > MAX_PENDING) pending.subList(0, pending.size - MAX_PENDING).clear()
            }
            return
        }
        focus.acquire(this)
        texts.forEachIndexed { i, t ->
            lastId = "u${System.nanoTime()}"
            tts.speak(t, if (flush && i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, lastId)
        }
    }

    fun stop() {
        synchronized(pending) { pending.clear() }
        if (ready) tts.stop()
        focus.release(this)
    }

    fun release() {
        tts.stop()
        tts.shutdown()
        focus.release(this)
    }

    private companion object {
        const val MAX_PENDING = 8
    }
}
