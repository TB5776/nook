package app.nook.assist

import android.content.Intent
import android.os.Bundle
import android.os.RemoteException
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import app.nook.voice.Assistant
import app.nook.voice.NookService

/**
 * Held by Android for as long as Nook is the chosen digital assistant. That starts Nook with the device and
 * lets it keep the microphone while other apps are on screen.
 */
class NookInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        NookService.start(this)
    }

    override fun onLaunchVoiceAssistFromKeyguard() = NookService.start(this, listen = true)
}

/** Runs for the assistant gesture or button. Nook draws its own pop-up, so this only starts it listening. */
class NookSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?) = object : VoiceInteractionSession(this) {
        override fun onPrepareShow(args: Bundle?, showFlags: Int) = setUiEnabled(false)

        override fun onShow(args: Bundle?, showFlags: Int) {
            super.onShow(args, showFlags)
            NookService.start(context, listen = true)
            finish()
        }
    }
}

/**
 * Lets other apps and keyboards use Nook's dictation. Android requires an assistant to provide one, and checks
 * that the caller may record audio before it gets here.
 */
class NookRecognitionService : RecognitionService() {
    override fun onStartListening(intent: Intent, callback: Callback) {
        val assistant = NookService.current?.assistant
        val started = assistant?.dictate(object : Assistant.Dictating {
            override fun onStart() = send { callback.readyForSpeech(Bundle()); callback.beginningOfSpeech() }
            override fun onPartial(text: String) = send { callback.partialResults(results(text)) }
            override fun onDone(text: String) = send {
                callback.endOfSpeech()
                if (text.isEmpty()) callback.error(SpeechRecognizer.ERROR_SPEECH_TIMEOUT) else callback.results(results(text))
            }
        }) ?: false
        if (!started) send { callback.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY) }
    }

    override fun onStopListening(callback: Callback) = onCancel(callback)
    override fun onCancel(callback: Callback) { NookService.current?.assistant?.stopDictating() }

    private fun results(text: String) =
        Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }

    /** The other app may have gone away. */
    private fun send(block: () -> Unit) = try { block() } catch (_: RemoteException) { }
}
