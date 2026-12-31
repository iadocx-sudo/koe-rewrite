package jp.himmel.claudebtn

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.annotation.TargetApi

/**
 * イヤホン接続中でも、Claudeアプリの音声入力はスマホのマイクで聞く。
 *
 * Claudeが前面にある間だけ録音の開始を見張り、始まったら「通話用の機器」をスマホ本体にする。
 * Androidは、最後に頼んだアプリの希望を優先する。ただし音を出していないアプリの希望は無視する（Android 14〜）ので、無音を流し続ける。
 * 録音が終わる・Claudeを離れる・電話やLINEの通話が始まると、すぐ手を引く。Bluetoothの設定は変えない。
 *
 * Claudeアプリは、イヤホン接続中の音声入力で自分から「通話モード」（MODE_IN_COMMUNICATION）にし、イヤホンのマイクを頼む（12/31に実機の記録で確認）。
 * Androidは通話モードの持ち主の希望を最優先し、持ち主は最後に通話モードにしたアプリ。だから、こちらも後から通話モードにして持ち主を引き取る。
 *
 * それだけでは足りない（12/31の実機、HyperOS・Android 16）。Claudeが始めたイヤホンの通話接続（SCO）が残り、残っている間はイヤホンが使われ続ける。
 * 接続が切られるのは「持ち主の希望がイヤホン→それ以外」に変わった時だけで、持ち主が交代しただけでは切られない。
 * だから、持ち主になってから自分も一度イヤホンを頼み（take）、つながったら本体に頼み直す（drop）。順番を変えないこと。
 *
 * 本物の通話との見分け（外さないこと。外すとLINEの通話がスマホのマイクになる）：
 *  - 着信中・電話中（RINGTONE、IN_CALL）
 *  - 通話用の録音（VOICE_COMMUNICATION）をしているアプリがある。LINEはこれ。Claudeの音声入力は VOICE_RECOGNITION
 *  - 録音の3秒以上前から通話モードだった（通話をミュートにして録音が止まっている場合に備える）
 */
@TargetApi(31)
class MicGuard(private val c: Context) {
    companion object {
        private const val TAG = "MicGuard"
        private const val HOTWORD = 1999          // 「OK Google」の待ち受け。録音とは数えない
        private val BT = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
        fun prefs(c: Context) = c.getSharedPreferences("cb", Context.MODE_PRIVATE)
        fun create(c: Context) = if (Build.VERSION.SDK_INT >= 31) MicGuard(c) else null
    }

    private val am = c.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var watching = false
    private var holding = false
    private var silence: AudioTrack? = null
    /** 通話モードになった時刻。0は見張りを始める前から。通話モードでなければ null */
    private var modeAt: Long? = null
    /** 今の通話モードが、Claudeの音声入力のものと分かっている */
    private var dictation = false
    private var round = 0
    private var waited = 0

    private fun log(m: String) { Log.i(TAG, m); Diag.log(c, "mic: $m") }

    private val recCb = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) = check(configs)
    }
    private val modeCb = AudioManager.OnModeChangedListener { m ->
        if (m == AudioManager.MODE_NORMAL) { modeAt = null; if (!holding) dictation = false }
        else if (modeAt == null) modeAt = SystemClock.elapsedRealtime()
        if (m != AudioManager.MODE_NORMAL && m != AudioManager.MODE_IN_COMMUNICATION) release("着信か電話 mode=$m")
    }
    private val leave = Runnable { stopNow() }
    private val take = Runnable { take() }
    private val drop = Runnable { drop() }
    private val verify = Runnable { verify() }

    /** Claudeが前面かどうか。キーボードなどで一瞬外れることがあるので、離れた時は少し待つ */
    fun front(on: Boolean) {
        main.removeCallbacks(leave)
        if (on && prefs(c).getBoolean("mic", true)) start() else if (watching) main.postDelayed(leave, 1200)
    }

    private fun start() {
        if (watching) return
        watching = true
        dictation = false
        modeAt = if (am.mode == AudioManager.MODE_NORMAL) null else 0L
        am.registerAudioRecordingCallback(recCb, main)
        am.addOnModeChangedListener(c.mainExecutor, modeCb)
        check(am.activeRecordingConfigurations)
    }

    fun stopNow() {
        main.removeCallbacks(leave)
        if (!watching) return
        watching = false
        am.unregisterAudioRecordingCallback(recCb)
        am.removeOnModeChangedListener(modeCb)
        release("leave")
    }

    private fun live(l: List<AudioRecordingConfiguration>) = l.filter { it.clientAudioSource != HOTWORD }
    private fun desc(l: List<AudioRecordingConfiguration>) =
        l.joinToString { "src${it.clientAudioSource}/dev${it.audioDevice?.type}" + if (it.isClientSilenced) "/silenced" else "" }

    private fun check(configs: List<AudioRecordingConfiguration>) {
        val l = live(configs)
        if (l.isEmpty()) { release("rec end"); return }
        if (!watching) return
        val call = callReason(l)
        if (call != null) { dictation = false; if (modeAt != null) modeAt = 0L; if (holding) release(call) else log("通話中なので何もしない（$call）mode=${am.mode} ${desc(l)}"); return }
        if (holding) return
        val test = Log.isLoggable("MicGuardTest", Log.DEBUG)      // エミュレータにはイヤホンが無いので、試験の時だけ省く
        if (!test && am.availableCommunicationDevices.none { it.type in BT }) return
        log("start ${desc(l)} mode=${am.mode} comm=${am.communicationDevice?.type}")
        holding = true; dictation = true; round = 1
        playSilence()
        main.postDelayed(take, 350)      // Claudeが通話モードにするのは、録音開始の前後0.2秒。それより後に持ち主になる
    }

    private fun callReason(l: List<AudioRecordingConfiguration>): String? {
        val m = am.mode; val t = modeAt
        return when {
            m == AudioManager.MODE_RINGTONE || m == AudioManager.MODE_IN_CALL -> "着信か電話"
            l.any { it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION } -> "通話用の録音"
            !dictation && t != null && SystemClock.elapsedRealtime() - t > 3000 -> "前から通話モード"
            else -> null
        }
    }

    private fun ask(types: Collection<Int>): Boolean {
        val d = am.availableCommunicationDevices.firstOrNull { it.type in types } ?: return false
        val ok = try { am.setCommunicationDevice(d) } catch (e: Throwable) { log("ERR $e"); false }
        log("request dev${d.type} ok=$ok")
        return ok
    }

    /** 1. 通話モードの持ち主になり、いったんイヤホンを頼む */
    private fun take() {
        if (!holding) return
        try {
            if (round > 1) am.mode = AudioManager.MODE_NORMAL      // 取り返し。持ち主の順番を新しくするため、いったん手放す
            am.mode = AudioManager.MODE_IN_COMMUNICATION
        } catch (e: Throwable) { log("ERR mode $e") }
        ask(BT)
        waited = 0
        main.postDelayed(drop, 300L * round)
    }

    /** 2. イヤホンの通話接続ができるのを待ち（最長1.5秒）、本体に頼み直す。これで接続が切れる */
    private fun drop() {
        if (!holding) return
        if (am.communicationDevice?.type !in BT && waited < 1500) { waited += 100; main.postDelayed(drop, 100); return }
        log("drop waited=$waited comm=${am.communicationDevice?.type}")
        val ear = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE; val spk = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        if (!(if (round == 1) ask(listOf(ear)) else ask(listOf(spk))) && !ask(listOf(ear, spk))) log("本体が見つからない")
        main.postDelayed(verify, 1500)
    }

    /** 3. 効いたかの記録。3回やって効かなければ手を引き、もとの録音の邪魔をしない */
    private fun verify() {
        if (!holding) return
        val l = live(am.activeRecordingConfigurations)
        val bad = l.any { it.audioDevice?.type in BT }
        log((if (!bad) "OK " else if (round < 3) "retry " else "NG ") + desc(l) + " round=$round mode=${am.mode} comm=${am.communicationDevice?.type}")
        if (!bad) return
        if (round < 3) { round++; take() } else release("効かない")
    }

    private fun playSilence() {
        try {
            val rate = 16000
            val buf = ByteArray(rate)      // 0.5秒ぶんの無音を繰り返す
            silence = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(buf.size).build()
                .apply { write(buf, 0, buf.size); setLoopPoints(0, buf.size / 2, -1); play() }
        } catch (e: Throwable) { log("ERR silence $e") }
    }

    private fun release(why: String) {
        main.removeCallbacks(take); main.removeCallbacks(drop); main.removeCallbacks(verify)
        if (!holding) return
        holding = false
        try { am.clearCommunicationDevice(); am.mode = AudioManager.MODE_NORMAL } catch (e: Throwable) { log("ERR clear $e") }
        try { silence?.stop(); silence?.release() } catch (_: Throwable) {}
        silence = null
        log("release $why")
    }
}
