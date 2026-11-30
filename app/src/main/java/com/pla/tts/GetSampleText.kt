package com.pla.tts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech

class GetSampleText : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val language = intent.getStringExtra("language").orEmpty()
        val supported = language.isEmpty() || language.equals("ind", true) || language.equals("id", true)
        val result = Intent().putExtra(TextToSpeech.Engine.EXTRA_SAMPLE_TEXT, if (supported) VoiceCatalog.SAMPLE_TEXT else "")
        setResult(if (supported) TextToSpeech.LANG_AVAILABLE else TextToSpeech.LANG_NOT_SUPPORTED, result)
        finish()
    }
}