package io.github.michelplima.parasiteeve2

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.sin

/**
 * "Parasite Eve II" em letras brancas e largas, sobre dois traços de pincel verde-água que se cruzam como uma hélice e
 * uma elipse dupla inclinada. Desenhado aqui, no espírito da tela de título, sem usar nenhuma arte do jogo. O clarão
 * respira, e fica parado quando o sistema está com as animações desligadas.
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
        val nome = Path()
        var x = 0f
        val fonte = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            textScaleX = 1.22f
        }
        // As iniciais e o "II" são maiores que o resto
        for((texto, corpo) in listOf("P" to 122f, "arasite" to 100f, " E" to 122f, "ve" to 100f, " II" to 122f)) {
            fonte.textSize = corpo
            nome.addPath(Path().also { fonte.getTextPath(texto, 0, texto.length, x, 0f, it) })
            x += fonte.measureText(texto)
        }
        @Suppress("DEPRECATION")
        val caixa = RectF().also { nome.computeBounds(it, true) }
        val k = minOf(w * .86f / caixa.width(), h * .36f / caixa.height())
        val meio = h * .5f
        nome.transform(Matrix().apply {
            setTranslate(-caixa.centerX(), -caixa.centerY())
            postScale(k, k)
            postTranslate(w / 2f, meio)
        })
        val metade = caixa.width() * k / 2

        // Os traços: do alto de um lado ao pé do outro, mais grossos no meio e afinando nas pontas
        val tracos = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(tracos).run {
            val t = Paint(Paint.ANTI_ALIAS_FLAG)
            for(lado in intArrayOf(-1, 1)) {
                val curva = Path().apply {
                    moveTo(w / 2f - metade * .86f, meio - lado * h * .34f)
                    cubicTo(w / 2f - metade * .3f, meio - lado * h * .62f, w / 2f - metade * .22f, meio + lado * h * .62f, w / 2f + metade * .2f, meio + lado * h * .3f)
                    cubicTo(w / 2f + metade * .45f, meio + lado * h * .1f, w / 2f + metade * .5f, meio - lado * h * .42f, w / 2f + metade * .92f, meio - lado * h * .3f)
                }
                val medida = PathMeasure(curva, false)
                val ponto = FloatArray(2)
                val passos = 900
                for(i in 0..passos) {
                    val f = i / passos.toFloat()
                    medida.getPosTan(medida.length * f, ponto, null)
                    val corpo = sin(f * Math.PI).toFloat()
                    val raio = h * (.009f + .043f * corpo * (.72f + .28f * sin(f * 17f + lado)))
                    val luz = .5f + .5f * sin(f * 11f + lado * 1.3f)
                    t.color = mistura(if(lado < 0) Cores.AGUA_ESCURA else Cores.AGUA, if(lado < 0) Cores.AGUA else Cores.AGUA_CLARA, luz * .7f)
                    drawCircle(ponto[0], ponto[1], raio, t)
                }
            }
        }

        val brilho = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val desfoque = Paint().apply { maskFilter = BlurMaskFilter(h * .07f, BlurMaskFilter.Blur.NORMAL) }
        val desvio = IntArray(2)
        val mancha = tracos.extractAlpha(desfoque, desvio)
        Canvas(brilho).drawBitmap(mancha, desvio[0].toFloat(), desvio[1].toFloat(), Paint().apply { color = Cores.AGUA; alpha = 0x90 })
        mancha.recycle()

        val frente = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(frente).run {
            drawBitmap(tracos, 0f, 0f, null)
            val t = Paint(Paint.ANTI_ALIAS_FLAG)
            t.style = Paint.Style.STROKE
            save()
            rotate(-24f, w / 2f, meio)
            for((folga, grossura) in listOf(0f to .011f, .026f to .006f)) {
                t.strokeWidth = h * grossura
                t.color = if(folga == 0f) Color.WHITE else Color.rgb(0xB8, 0xC8, 0xC4)
                drawOval(w / 2f - h * (.27f - folga), meio - h * (.47f - folga * .4f), w / 2f + h * (.27f - folga * .3f), meio + h * (.47f - folga), t)
            }
            restore()
            // Um contorno escuro separa o nome dos traços atrás dele
            t.color = Color.argb(0xB0, 0, 0, 0)
            t.strokeJoin = Paint.Join.ROUND
            t.strokeWidth = h * .028f
            drawPath(nome, t)
            t.style = Paint.Style.FILL
            t.color = Color.WHITE
            drawPath(nome, t)
        }
        tracos.recycle()
        clarao = brilho
        letreiro = frente
    }

    private fun mistura(a: Int, b: Int, f: Float): Int {
        fun canal(x: Int, y: Int) = (x + (y - x) * f).toInt()
        return Color.rgb(canal(Color.red(a), Color.red(b)), canal(Color.green(a), Color.green(b)), canal(Color.blue(a), Color.blue(b)))
    }

    override fun onDraw(c: Canvas) {
        val frente = letreiro ?: return
        tintaClarao.alpha = ((if(pulso.isRunning) pulso.animatedValue as Float else 1f) * 255).toInt()
        c.drawBitmap(clarao!!, 0f, 0f, tintaClarao)
        c.drawBitmap(frente, 0f, 0f, null)
    }
}
