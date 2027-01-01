package com.fightedu.coach

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Koç konuşurken kullanıcının müziğini kısar (kapatmaz); konuşma bitince geri bırakır.
 * Ses kayıtları ve konuşma motoru aynı odağı paylaşır: odak, konuşan HERHANGİ biri varken tutulur ve ancak
 * hepsi bitince bırakılır (biri bitince diğeri hâlâ konuşurken müzik yeniden yükselmez).
 * TTS bitiş geri çağrıları ayrı bir iş parçacığından geldiği için işlemler eşzamanlanır.
 */
class AudioFocus(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(SPEECH)
        .setOnAudioFocusChangeListener { }
        .build()
    private var held = false
    private val owners = HashSet<Any>()

    /** [owner] konuşmaya başladı. */
    @Synchronized
    fun acquire(owner: Any) {
        owners += owner
        if (held) return
        held = am?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    /** [owner] sustu; başka konuşan yoksa odak bırakılır. */
    @Synchronized
    fun release(owner: Any) {
        owners -= owner
        if (!held || owners.isNotEmpty()) return
        am?.abandonAudioFocusRequest(request)
        held = false
    }

    companion object {
        val SPEECH: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
