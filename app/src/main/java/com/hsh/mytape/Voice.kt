package com.hsh.mytape

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * 마이크로 곡 이름 듣기.
 *
 *  · 마이크를 한 번 누르면 듣기 시작 (마이크에 빨간 불)
 *  · 다시 누르면 듣기를 멈추고, 그때까지 들은 말로 검색
 *  · 말을 멈추고 조용하면 저절로 멈춤 (약 2초 — 폰의 인식기가 최종으로 정함)
 *  · 듣는 동안 들리는 말을 검색창에 바로바로 보여 준다
 *  · 시작하자마자(말하기 전) 오는 '알아들은 말 없음'은 안드로이드 인식기의 알려진 오류라 한 번 다시 듣는다
 *
 * 인식기가 없는 폰이면 안드로이드 기본 '말로 검색' 화면을 부른다.
 */
class VoiceSearch(
    private val activity: Activity,
    private val onText: (String) -> Unit,
    private val onState: (listening: Boolean) -> Unit,
    private val onError: (String) -> Unit,
    /** 듣는 중 들린 말 (검색창에 바로 보여 줌) */
    private val onPartial: (String) -> Unit = {},
    /** 듣기를 시작했다 (재생 중인 노래를 잠깐 멈출 때) */
    private val onStart: () -> Unit = {},
    /** 아무 말도 못 듣고 끝났다 (취소·실패) — 멈췄던 노래를 다시 틀 때 */
    private val onNothing: () -> Unit = {},
) {
    private var recognizer: SpeechRecognizer? = null

    /** 듣는 중인지 (마이크 빨간 불) */
    var running = false
        private set

    private var startedAt = 0L
    private var heardSpeech = false
    private var retried = false
    private var lastPartial = ""
    private var userStopped = false

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(activity)

    /** 마이크 누르기 — 듣는 중이면 멈추고 검색, 아니면 듣기 시작 */
    fun toggle() {
        if (running) finish() else start()
    }

    fun start() {
        if (running) return
        retried = false
        lastPartial = ""
        userStopped = false
        onStart()
        DebugLog.add("마이크 켬 — 듣기 시작")
        begin()
    }

    private fun begin() {
        release()
        heardSpeech = false
        startedAt = SystemClock.elapsedRealtime()
        val r = try {
            SpeechRecognizer.createSpeechRecognizer(activity)
        } catch (e: Exception) {
            fail("음성 인식을 시작하지 못했어요", "인식기 만들기 실패: ${e.message}")
            return
        }
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                running = true
                onState(true)
            }

            override fun onBeginningOfSpeech() {
                heardSpeech = true
            }

            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                val quick = SystemClock.elapsedRealtime() - startedAt < 1200
                val noMatch = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                // 말하기도 전에 바로 온 '알아들은 말 없음' — 한 번 다시 듣는다
                if (noMatch && quick && !heardSpeech && !retried && !userStopped) {
                    retried = true
                    DebugLog.add("인식기가 바로 '말 없음'을 줌 — 한 번 다시 듣기")
                    begin()
                    return
                }
                // 다시 눌러 멈췄는데 들은 말(중간 결과)이 있으면 그걸로 검색
                if (userStopped && lastPartial.isNotBlank()) {
                    done(lastPartial)
                    return
                }
                if (userStopped && noMatch) {
                    end()
                    DebugLog.add("마이크 끔 — 들은 말 없음")
                    onNothing()
                    return
                }
                fail(
                    when (error) {
                        // 못 알아들음 — 글은 띄우지 않는다 (빨간 불이 꺼지는 것으로 충분)
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> ""
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요해요"
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "인터넷에 연결되어 있지 않아요"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "잠시 뒤에 다시 눌러 주세요"
                        SpeechRecognizer.ERROR_AUDIO -> "마이크 소리를 받지 못했어요"
                        else -> "목소리를 듣지 못했어요"
                    },
                    "인식 실패 코드=$error 말들림=${if (heardSpeech) 1 else 0}",
                )
            }

            override fun onResults(results: Bundle?) {
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                // 후보 중 비어 있지 않은 첫 번째
                val text = list.firstOrNull { it.isNotBlank() }?.trim() ?: lastPartial.trim()
                if (text.isNotEmpty()) {
                    done(text)
                } else if (userStopped) {
                    end()
                    onNothing()
                } else {
                    fail("", "인식 결과가 비어 있음")
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                if (t.isNotEmpty()) {
                    lastPartial = t
                    onPartial(t)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, activity.packageName)
            // 말을 멈추고 이만큼 조용하면 끝 (폰 인식기가 최종으로 정함)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
        }
        try {
            running = true
            onState(true)
            r.startListening(intent)
        } catch (e: Exception) {
            fail("음성 인식을 시작하지 못했어요", "듣기 시작 실패: ${e.message}")
        }
    }

    /** 다시 눌렀을 때 — 듣기를 멈추고 그때까지 들은 말로 검색 */
    fun finish() {
        if (!running) return
        userStopped = true
        DebugLog.add("마이크 다시 누름 — 듣기 멈춤")
        try {
            recognizer?.stopListening()
        } catch (e: Exception) {
            if (lastPartial.isNotBlank()) done(lastPartial) else {
                end()
                onNothing()
            }
        }
    }

    private fun done(text: String) {
        end()
        DebugLog.add("인식됨: $text")
        onText(text)
    }

    private fun fail(message: String, log: String) {
        end()
        DebugLog.add(log)
        if (message.isNotBlank()) onError(message)
        onNothing()
    }

    private fun end() {
        running = false
        onState(false)
        release()
    }

    /** 인식기가 없는 폰 — 안드로이드 '말로 검색' 화면에 맡긴다 */
    fun fallbackIntent(): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "듣고 싶은 곡 이름을 말해 주세요")
        }
    }

    /** 화면을 떠날 때 — 듣기를 취소 (멈췄던 노래는 다시) */
    fun stop() {
        val wasRunning = running
        release()
        if (wasRunning) {
            running = false
            onState(false)
            DebugLog.add("화면을 떠나 듣기 취소")
            onNothing()
        }
    }

    private fun release() {
        val r = recognizer ?: return
        recognizer = null
        try {
            r.cancel()
        } catch (e: Exception) {
        }
        try {
            r.destroy()
        } catch (e: Exception) {
        }
    }

    fun destroy() {
        stop()
    }
}
