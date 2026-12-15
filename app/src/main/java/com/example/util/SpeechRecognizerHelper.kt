package com.example.util

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

class SpeechRecognizerHelper(
    private val context: Context,
    private val onResult: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onListeningStateChange: (Boolean) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var lastPartialText: String = ""
    private val recognizerIntent: Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA") // Use Arabic SA
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-SA")
        putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, "ar-SA")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 5000L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 5000L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 3000L)
    }

    fun startListening() {
        mainHandler.post {
            try {
                lastPartialText = ""
                if (speechRecognizer == null) {
                    speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext).apply {
                        setRecognitionListener(object : RecognitionListener {
                            override fun onReadyForSpeech(params: Bundle?) {
                                mainHandler.post { onListeningStateChange(true) }
                            }

                            override fun onBeginningOfSpeech() {}

                            override fun onRmsChanged(rmsdB: Float) {}

                            override fun onBufferReceived(buffer: ByteArray?) {}

                            override fun onEndOfSpeech() {
                                mainHandler.post { onListeningStateChange(false) }
                            }

                            override fun onError(error: Int) {
                                val (message, errCode) = when (error) {
                                    SpeechRecognizer.ERROR_AUDIO -> "خطأ في الصوت" to "VOICE-AUDIO"
                                    SpeechRecognizer.ERROR_CLIENT -> "خطأ من الهاتف" to "VOICE-CLIENT"
                                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "صلاحيات غير كافية" to "VOICE-PERM"
                                    SpeechRecognizer.ERROR_NETWORK -> "خطأ في الشبكة" to "VOICE-NET"
                                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "انتهت مهلة الشبكة" to "VOICE-NET-TIMEOUT"
                                    SpeechRecognizer.ERROR_NO_MATCH -> "لم أسمعك جيداً" to "VOICE-NO-MATCH"
                                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "النظام مشغول" to "VOICE-BUSY"
                                    SpeechRecognizer.ERROR_SERVER -> "خطأ في الخادم" to "VOICE-SERVER"
                                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "انتهت مهلة التحدث" to "VOICE-TIMEOUT"
                                    else -> "خطأ غير معروف" to "VOICE-ERR-$error"
                                }
                                val formatted = AppErrorFormatter.withCode(message, errCode)
                                Log.e("SpeechRecognizerHelper", "Error code: $error - $formatted")
                                mainHandler.post {
                                    onListeningStateChange(false)
                                    if (lastPartialText.isNotBlank() && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                                        onResult(lastPartialText)
                                    } else {
                                        onError(formatted)
                                    }
                                }
                            }

                            override fun onResults(results: Bundle?) {
                                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                val finalResult = if (!matches.isNullOrEmpty()) matches[0] else lastPartialText
                                if (finalResult.isNotBlank()) {
                                    mainHandler.post {
                                        onListeningStateChange(false)
                                        onResult(finalResult)
                                    }
                                } else {
                                    mainHandler.post {
                                        onListeningStateChange(false)
                                        onError(AppErrorFormatter.withCode("لم أسمعك جيداً", "VOICE-NO-MATCH"))
                                    }
                                }
                            }

                            override fun onPartialResults(partialResults: Bundle?) {
                                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                if (!matches.isNullOrEmpty() && matches[0].isNotBlank()) {
                                    lastPartialText = matches[0]
                                }
                            }

                            override fun onEvent(eventType: Int, params: Bundle?) {}
                        })
                    }
                }
                speechRecognizer?.startListening(recognizerIntent)
            } catch (e: Exception) {
                Log.e("SpeechRecognizerHelper", "Failed to start listening", e)
                onError(AppErrorFormatter.withCode("فشل بدء التعرف على الصوت", AppErrorFormatter.exceptionCode("VOICE-START", e)))
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
            } catch (e: Exception) {
                Log.e("SpeechRecognizerHelper", "Failed to stop listening", e)
            }
            onListeningStateChange(false)
        }
    }

    fun destroy() {
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
            } catch (e: Exception) {
                Log.e("SpeechRecognizerHelper", "Failed to destroy speech recognizer", e)
            }
            speechRecognizer = null
        }
    }
}
