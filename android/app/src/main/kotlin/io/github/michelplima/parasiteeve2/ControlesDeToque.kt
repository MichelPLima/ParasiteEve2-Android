package io.github.michelplima.parasiteeve2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Controle de PlayStation na tela. Soma-se ao controle físico; some quando ele é usado e volta com um toque.
 */
@SuppressLint("ViewConstructor")
class ControlesDeToque(context: Context, private val abrirMenu: () -> Unit, private val perguntarSaida: () -> Unit) : View(context) {
    private class Botao(val rotulo: String, val numero: Int) {
        val bit = if(numero < 0) 0 else 1 shl numero
        var x = 0f
        var y = 0f
        var raio = 0f
        fun contem(px: Float, py: Float, folga: Float) = hypot(px - x, py - y) <= raio * folga
    }

    private val xis = Botao("✕", Ponte.XIS)
    private val bola = Botao("○", Ponte.BOLA)
    private val quadrado = Botao("□", Ponte.QUADRADO)
    private val triangulo = Botao("△", Ponte.TRIANGULO)
    private val l1 = Botao("L1", Ponte.L1)
    private val l2 = Botao("L2", Ponte.L2)
    private val r1 = Botao("R1", Ponte.R1)
    private val r2 = Botao("R2", Ponte.R2)
    private val select = Botao("SEL", Ponte.SELECT)
    private val start = Botao("STA", Ponte.START)
    private val menu = Botao("☰", -1)
    private val botoes = listOf(xis, bola, quadrado, triangulo, l1, l2, r1, r2, select, start)
    private val direcional = Botao("", -1)

    private var mascara = 0
    private var enviada = 0
    private var menuDesde = 0L
    private val saidaPorToqueLongo = Runnable { menuDesde = 0; perguntarSaida() }

    private val fundo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borda = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.argb(165, 0x4A, 0xCF, 0xB8) }
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.argb(200, 0xE4, 0xFF, 0xF8) }

    override fun onSizeChanged(w: Int, h: Int, wAnterior: Int, hAnterior: Int) {
        val u = min(h / 100f, w / 170f)
        fun Botao.em(px: Float, py: Float, raio: Float) { x = px; y = py; this.raio = raio * u }
        direcional.em(27 * u, h - 30 * u, 20f)
        val cx = w - 27 * u
        val cy = h - 30 * u
        bola.em(cx + 14 * u, cy, 8f)
        xis.em(cx, cy + 14 * u, 8f)
        triangulo.em(cx, cy - 14 * u, 8f)
        quadrado.em(cx - 14 * u, cy, 8f)
        l1.em(12 * u, 30 * u, 7.5f)
        l2.em(12 * u, 12 * u, 7.5f)
        r1.em(w - 12 * u, 30 * u, 7.5f)
        r2.em(w - 12 * u, 12 * u, 7.5f)
        // No alto, ao lado dos outros: embaixo ao centro cobririam os textos do jogo
        select.em(29 * u, 10 * u, 6f)
        start.em(w - 29 * u, 10 * u, 6f)
        menu.em(w / 2f, 8 * u, 6f)
        borda.strokeWidth = .5f * u
    }

    fun mostrar(sim: Boolean) {
        val nova = if(sim) VISIBLE else INVISIBLE
        if(nova != visibility) {
            visibility = nova
            requestLayout() // sem isto a SurfaceView do jogo continua recortando esta área, e nada aparece
        }
        soltarTudo()
    }

    fun soltarTudo() {
        removeCallbacks(saidaPorToqueLongo)
        menuDesde = 0
        mascara = 0
        enviar()
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when(e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if(menu.contem(e.x, e.y, 1.3f)) {
                    menuDesde = e.eventTime
                    postDelayed(saidaPorToqueLongo, 800)
                    return true
                }
                if(ler(e, -1) == 0 && !direcional.contem(e.x, e.y, 1.3f)) return false
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(saidaPorToqueLongo)
                if(menuDesde != 0L) abrirMenu()
                menuDesde = 0
                aplicar(0)
                return true
            }
            MotionEvent.ACTION_CANCEL -> { soltarTudo(); return true }
        }
        aplicar(ler(e, if(e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1))
        return true
    }

    private fun ler(e: MotionEvent, saindo: Int): Int {
        var m = 0
        for(i in 0 until e.pointerCount) {
            if(i == saindo) continue
            val px = e.getX(i)
            val py = e.getY(i)
            for(botao in botoes) if(botao.contem(px, py, 1.2f)) m = m or botao.bit
            if(direcional.contem(px, py, 1.4f)) {
                val dx = px - direcional.x
                val dy = py - direcional.y
                val morto = direcional.raio * .22f
                // Diagonal só quando os dois eixos são parecidos: evita andar torto sem querer
                if(abs(dx) > morto && abs(dx) > abs(dy) * .45f) m = m or if(dx < 0) BIT_ESQUERDA else BIT_DIREITA
                if(abs(dy) > morto && abs(dy) > abs(dx) * .45f) m = m or if(dy < 0) BIT_CIMA else BIT_BAIXO
            }
        }
        return m
    }

    private fun aplicar(nova: Int) {
        if(nova == mascara) return
        mascara = nova
        enviar()
        invalidate()
    }

    private fun enviar() {
        for(i in 0..Ponte.DIREITA) if((mascara xor enviada) shr i and 1 != 0) Ponte.botao(Ponte.TELA, i, mascara shr i and 1 != 0)
        enviada = mascara
    }

    override fun onDraw(c: Canvas) {
        for(botao in botoes) desenhar(c, botao, mascara and botao.bit != 0)
        desenhar(c, menu, false)
        desenhar(c, direcional, false)
        val d = direcional.raio * .62f
        fun seta(simbolo: String, dx: Float, dy: Float, bit: Int) {
            letra.textSize = direcional.raio * .5f
            letra.alpha = if(mascara and bit != 0) 255 else 140
            c.drawText(simbolo, direcional.x + dx, direcional.y + dy + letra.textSize * .35f, letra)
        }
        seta("▲", 0f, -d, BIT_CIMA)
        seta("▼", 0f, d, BIT_BAIXO)
        seta("◀", -d, 0f, BIT_ESQUERDA)
        seta("▶", d, 0f, BIT_DIREITA)
    }

    private fun desenhar(c: Canvas, botao: Botao, apertado: Boolean) {
        fundo.color = if(apertado) Color.argb(150, 0x2F, 0xB5, 0x9E) else Color.argb(75, 0, 0x14, 0x11)
        c.drawCircle(botao.x, botao.y, botao.raio, fundo)
        c.drawCircle(botao.x, botao.y, botao.raio, borda)
        letra.alpha = 200
        letra.textSize = botao.raio * if(botao.rotulo.length > 1) .6f else .9f
        c.drawText(botao.rotulo, botao.x, botao.y + letra.textSize * .35f, letra)
    }

    private companion object {
        const val BIT_CIMA = 1 shl Ponte.CIMA
        const val BIT_BAIXO = 1 shl Ponte.BAIXO
        const val BIT_ESQUERDA = 1 shl Ponte.ESQUERDA
        const val BIT_DIREITA = 1 shl Ponte.DIREITA
    }
}
