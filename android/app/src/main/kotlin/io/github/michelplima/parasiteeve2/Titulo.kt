package io.github.michelplima.parasiteeve2

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator

/**
 * "PARASITE EVE" em metal frio sobre um "II" incandescente, com um clarão que respira. Desenhado aqui (nenhuma arte do
 * jogo). Fica parado quando o sistema está com as animações desligadas.
 */
@SuppressLint("ViewConstructor")
class Titulo(c: Context) : View(c) {
    private var letreiro: Bitmap? = null
    private var clarao: Bitmap? = null
    private val tintaClarao = Paint()
    private val pulso = ValueAnimator.ofFloat(.45f, 1f).apply {
        duration = 2600
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { invalidate() }
    }

    init {
        contentDescription = c.getString(R.string.app_name)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun animar(liga: Boolean) = if(liga && ValueAnimator.areAnimatorsEnabled()) pulso.start() else pulso.cancel()

    override fun onDetachedFromWindow() {
        pulso.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, wAntes: Int, hAntes: Int) {
        letreiro = null
        clarao = null
        if(w < 100 || h < 40) return

        // Montado com corpo 100 (linha de base em 0) e depois ajustado ao espaço
        fun letras(texto: String, corpo: Float, esticada: Float, espaco: Float) = Path().also { p ->
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                textSize = corpo
                textScaleX = esticada
                letterSpacing = espaco
            }.getTextPath(texto, 0, texto.length, 0f, 0f, p)
        }
        @Suppress("DEPRECATION")
        fun caixa(p: Path) = RectF().also { p.computeBounds(it, true) }
        val nome = letras("PARASITE EVE", 100f, 1.05f, .06f)
        val dois = letras("II", 185f, 1.5f, .02f)
        val cn = caixa(nome)
        val cd = caixa(dois)
        dois.offset(cn.centerX() - cd.centerX(), cn.centerY() - cd.centerY())

        val tudo = RectF(cn).apply { union(caixa(dois)) }
        val folga = h * .1f
        val m = Matrix().apply { setRectToRect(tudo, RectF(folga, folga, w - folga, h - folga), Matrix.ScaleToFit.CENTER) }
        nome.transform(m)
        dois.transform(m)
        val an = caixa(nome)
        val ad = caixa(dois)

        val t = Paint(Paint.ANTI_ALIAS_FLAG)
        val brilho = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(brilho).run {
            t.color = Color.rgb(0xF0, 0x50, 0x18)
            t.maskFilter = BlurMaskFilter(h * .1f, BlurMaskFilter.Blur.NORMAL)
            drawPath(dois, t)
        }

        val frente = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(frente).run {
            t.reset()
            t.isAntiAlias = true
            t.shader = LinearGradient(0f, ad.top, 0f, ad.bottom, intArrayOf(Color.rgb(0x6A, 0x12, 0x06), Color.rgb(0xE8, 0x58, 0x1C),
                Color.rgb(0xE8, 0x58, 0x1C), Color.rgb(0x58, 0x0E, 0x06)), floatArrayOf(0f, .38f, .62f, 1f), Shader.TileMode.CLAMP)
            drawPath(dois, t)
            // Um contorno escuro separa o nome do "II" atrás dele
            t.shader = null
            t.color = Color.argb(0xE0, 0x08, 0x06, 0x06)
            t.style = Paint.Style.STROKE
            t.strokeJoin = Paint.Join.ROUND
            t.strokeWidth = h * .045f
            drawPath(nome, t)
            t.style = Paint.Style.FILL
            t.shader = LinearGradient(0f, an.top, 0f, an.bottom, intArrayOf(Color.WHITE, Color.rgb(0xC4, 0xCE, 0xD4), Color.rgb(0x78, 0x86, 0x90),
                Color.rgb(0xD4, 0xDC, 0xE0)), floatArrayOf(0f, .45f, .55f, 1f), Shader.TileMode.CLAMP)
            drawPath(nome, t)
        }
        clarao = brilho
        letreiro = frente
    }

    override fun onDraw(c: Canvas) {
        val frente = letreiro ?: return
        tintaClarao.alpha = ((if(pulso.isRunning) pulso.animatedValue as Float else 1f) * 255).toInt()
        c.drawBitmap(clarao!!, 0f, 0f, tintaClarao)
        c.drawBitmap(frente, 0f, 0f, null)
    }
}
