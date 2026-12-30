package io.github.michelplima.parasiteeve2

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max

/** O jogo: uma superfície que o motor desenha, o controle físico e os botões na tela. */
class GameActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var tela: SurfaceView
    private lateinit var toque: ControlesDeToque
    private var perguntando = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Idioma.aplicar(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        tela = SurfaceView(this).apply { holder.addCallback(this@GameActivity) }
        toque = ControlesDeToque(this, ::abrirMenu, ::perguntarSaida).apply { mostrar(!temControleFisico()) }
        setContentView(FrameLayout(this).apply { addView(tela); addView(toque) })
        Ponte.aoTerminar = ::terminou
        Ponte.iniciar(Arquivos.pasta(this).path) // uma vez por processo; depois disso não faz nada
    }

    // ---- fim do jogo ----

    /** Vem da thread do jogo, que espera o processo ser encerrado. */
    private fun terminou(motivo: String, texto: String) = runOnUiThread {
        when(motivo) {
            "restart" -> startActivity(Intent(this, ReinicioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(ReinicioActivity.PROCESSO, Process.myPid()))
            else -> {
                if(motivo == "error") Arquivos.erro(this).writeText(texto)
                finish()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // O motor guarda estado global que a próxima partida não pode herdar. O cartão de memória já é gravado a cada escrita
        if(isFinishing) Process.killProcess(Process.myPid())
    }

    // ---- tela ----

    override fun surfaceCreated(h: SurfaceHolder) {
        if(Build.VERSION.SDK_INT >= 30) h.surface.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
        Ponte.superficie(h.surface)
    }
    override fun surfaceChanged(h: SurfaceHolder, formato: Int, largura: Int, altura: Int) = Ponte.tamanho(largura, altura)
    override fun surfaceDestroyed(h: SurfaceHolder) = Ponte.superficie(null)

    override fun onResume() {
        super.onResume()
        if(!perguntando) Ponte.pausar(false)
        tela.post(vibrar)
    }

    override fun onPause() {
        tela.removeCallbacks(vibrar)
        pararVibracao()
        toque.soltarTudo()
        Ponte.soltar(Ponte.CONTROLE)
        Ponte.pausar(true)
        super.onPause()
    }

    override fun onWindowFocusChanged(temFoco: Boolean) {
        super.onWindowFocusChanged(temFoco)
        if(temFoco) telaCheia() else { toque.soltarTudo(); Ponte.soltar(Ponte.CONTROLE) }
    }

    @Suppress("DEPRECATION") // WindowInsetsController só existe a partir do Android 11 (minSdk é 29)
    private fun telaCheia() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    // ---- controle físico ----

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(evento: KeyEvent): Boolean {
        val doControle = evento.isFromSource(InputDevice.SOURCE_GAMEPAD) || evento.isFromSource(InputDevice.SOURCE_JOYSTICK)
        // Em portáteis como o Odin, o Voltar físico vem do próprio controle. Só é do jogo se o controle o usa como Select
        val voltarEhSelect = doControle && evento.device?.hasKeys(KeyEvent.KEYCODE_BUTTON_SELECT)?.get(0) == false
        if(evento.keyCode == KeyEvent.KEYCODE_BACK && !voltarEhSelect) {
            // Voltar: toque curto abre o menu do jogo; segurar pergunta se quer sair
            if(evento.action == KeyEvent.ACTION_DOWN && evento.repeatCount == 0) evento.startTracking()
            if(evento.action == KeyEvent.ACTION_DOWN && evento.isLongPress) perguntarSaida()
            else if(evento.action == KeyEvent.ACTION_UP && !evento.isCanceled &&
                evento.eventTime - evento.downTime < 500) abrirMenu()
            return true
        }
        val botao = BOTOES[evento.keyCode] ?: return super.dispatchKeyEvent(evento)
        if(doControle) toque.mostrar(false)
        if(evento.action != KeyEvent.ACTION_MULTIPLE && evento.repeatCount == 0)
            Ponte.botao(Ponte.CONTROLE, botao, evento.action == KeyEvent.ACTION_DOWN)
        return true
    }

    private var hatX = 0
    private var hatY = 0

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if(!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.actionMasked != MotionEvent.ACTION_MOVE)
            return super.dispatchGenericMotionEvent(e)
        fun tem(eixo: Int) = e.device?.getMotionRange(eixo, e.source) != null
        // O analógico direito vem em Z e RZ; em alguns controles, em RX e RY
        val z = tem(MotionEvent.AXIS_Z) && tem(MotionEvent.AXIS_RZ)
        val eixos = floatArrayOf(
            e.getAxisValue(MotionEvent.AXIS_X), -e.getAxisValue(MotionEvent.AXIS_Y),
            e.getAxisValue(if(z) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX),
            -e.getAxisValue(if(z) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY),
            max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)),
            max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)))
        eixos.forEachIndexed { i, v -> Ponte.eixo(Ponte.CONTROLE, i, v) }

        fun direcao(v: Float) = if(v < -.5f) -1 else if(v > .5f) 1 else 0
        val x = direcao(e.getAxisValue(MotionEvent.AXIS_HAT_X))
        val y = direcao(e.getAxisValue(MotionEvent.AXIS_HAT_Y))
        if(x != hatX) {
            hatX = x
            Ponte.botao(Ponte.CONTROLE, Ponte.ESQUERDA, x < 0)
            Ponte.botao(Ponte.CONTROLE, Ponte.DIREITA, x > 0)
        }
        if(y != hatY) {
            hatY = y
            Ponte.botao(Ponte.CONTROLE, Ponte.CIMA, y < 0)
            Ponte.botao(Ponte.CONTROLE, Ponte.BAIXO, y > 0)
        }
        if(x != 0 || y != 0 || eixos.any { abs(it) > .5f }) toque.mostrar(false)
        return true
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if(e.actionMasked == MotionEvent.ACTION_DOWN && e.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) toque.mostrar(true)
        return super.dispatchTouchEvent(e)
    }

    private fun temControleFisico() = InputDevice.getDeviceIds().any { id ->
        InputDevice.getDevice(id)?.let { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_GAMEPAD) } == true
    }

    // ---- vibração ----

    private var forca = 0
    private var desde = 0L

    /** O motor diz a vibração do momento; o Android só vibra por um tempo marcado, então ela é renovada. */
    private val vibrar = object : Runnable {
        override fun run() {
            val v = Ponte.vibracao()
            val nova = max(v shr 8, (v and 0xFF) / 2).coerceIn(0, 255)
            val agora = System.currentTimeMillis()
            if(nova == 0) pararVibracao()
            else if(nova != forca || agora - desde > 800) {
                forca = nova
                desde = agora
                vibrador()?.vibrate(VibrationEffect.createOneShot(1000, nova))
            }
            tela.postDelayed(this, 33)
        }
    }

    private fun pararVibracao() {
        if(forca != 0) vibrador()?.cancel()
        forca = 0
    }

    /** O do controle em uso, se ele tiver; senão, o do aparelho. */
    @Suppress("DEPRECATION")
    private fun vibrador(): Vibrator? = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
        .firstOrNull { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_GAMEPAD) && it.vibrator.hasVibrator() }?.vibrator
        ?: (getSystemService(VIBRATOR_SERVICE) as Vibrator).takeIf { it.hasVibrator() }

    // ---- menu e saída ----

    /** O menu de pausa do jogo; onde ele não pode abrir (filmes, abertura), a pergunta de saída. */
    private fun abrirMenu() { if(Ponte.menu()) perguntarSaida() }

    private fun perguntarSaida() {
        if(perguntando) return
        perguntando = true
        toque.soltarTudo()
        Ponte.soltar(Ponte.CONTROLE)
        Ponte.pausar(true)
        AlertDialog.Builder(this, R.style.Caixa)
            .setTitle(R.string.sair_pergunta)
            .setMessage(R.string.sair_aviso)
            .setPositiveButton(R.string.sair) { _, _ -> finish() }
            .setNegativeButton(R.string.continuar, null)
            .setOnDismissListener {
                perguntando = false
                if(!isFinishing) { Ponte.pausar(false); telaCheia() }
            }
            .show()
            .window?.setBackgroundDrawable(Janela(max(1, resources.displayMetrics.run { minOf(heightPixels, widthPixels) } / 250)))
    }

    private companion object {
        val BOTOES = mapOf(
            KeyEvent.KEYCODE_BUTTON_A to Ponte.XIS, KeyEvent.KEYCODE_BUTTON_B to Ponte.BOLA,
            KeyEvent.KEYCODE_BUTTON_X to Ponte.QUADRADO, KeyEvent.KEYCODE_BUTTON_Y to Ponte.TRIANGULO,
            KeyEvent.KEYCODE_BUTTON_L1 to Ponte.L1, KeyEvent.KEYCODE_BUTTON_R1 to Ponte.R1,
            KeyEvent.KEYCODE_BUTTON_L2 to Ponte.L2, KeyEvent.KEYCODE_BUTTON_R2 to Ponte.R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL to Ponte.L3, KeyEvent.KEYCODE_BUTTON_THUMBR to Ponte.R3,
            KeyEvent.KEYCODE_BUTTON_START to Ponte.START, KeyEvent.KEYCODE_BUTTON_SELECT to Ponte.SELECT,
            KeyEvent.KEYCODE_BACK to Ponte.SELECT,
            KeyEvent.KEYCODE_DPAD_UP to Ponte.CIMA, KeyEvent.KEYCODE_DPAD_DOWN to Ponte.BAIXO,
            KeyEvent.KEYCODE_DPAD_LEFT to Ponte.ESQUERDA, KeyEvent.KEYCODE_DPAD_RIGHT to Ponte.DIREITA)
    }
}
