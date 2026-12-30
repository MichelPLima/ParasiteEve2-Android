package io.github.michelplima.parasiteeve2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import kotlin.math.max

/** Cores dos menus do jogo: quase preto, cinza frio e o laranja-avermelhado da mitocôndria. */
object Cores {
    val BRANCO = Color.rgb(0xE8, 0xEC, 0xEE)
    val APAGADO = Color.rgb(0x7C, 0x88, 0x8E)
    val DESTAQUE = Color.rgb(0xFF, 0xB0, 0x68)
    val BRASA = Color.rgb(0xB8, 0x30, 0x14)
    val METAL = Color.rgb(0x5C, 0x6A, 0x72)
    val FUNDO = Color.rgb(0x07, 0x08, 0x0A)
}

abstract class Desenho : Drawable() {
    protected val tinta = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filtro: ColorFilter?) {}
    @Deprecated("Exigido pela classe base")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** O fundo da tela: preto, com um brilho de brasa subindo por trás do título. */
class Fundo : Desenho() {
    override fun draw(c: Canvas) {
        c.drawColor(Cores.FUNDO)
        tinta.shader = RadialGradient(bounds.exactCenterX(), bounds.height() * .12f, max(1f, bounds.width() * .55f),
            intArrayOf(Color.rgb(0x4C, 0x14, 0x0A), Color.rgb(0x18, 0x0A, 0x0A), Color.TRANSPARENT), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(bounds, tinta)
    }
}

/** Painel escuro de borda fina, com cantos marcados. [u] é a unidade de medida da tela inicial. */
class Janela(private val u: Int) : Desenho() {
    override fun draw(c: Canvas) {
        val e = bounds.left.toFloat()
        val a = bounds.top.toFloat()
        val d = bounds.right.toFloat()
        val b = bounds.bottom.toFloat()
        tinta.style = Paint.Style.FILL
        tinta.color = Color.argb(0xD8, 0x0E, 0x12, 0x15)
        c.drawRect(e, a, d, b, tinta)
        tinta.style = Paint.Style.STROKE
        tinta.strokeWidth = .6f * u
        tinta.color = Color.rgb(0x30, 0x3A, 0x40)
        c.drawRect(e + .3f * u, a + .3f * u, d - .3f * u, b - .3f * u, tinta)
        tinta.strokeWidth = 1.2f * u
        tinta.color = Cores.METAL
        val l = 9f * u
        val f = .6f * u
        c.drawLines(floatArrayOf(
            e, a + f, e + l, a + f, e + f, a, e + f, a + l,
            d - l, a + f, d, a + f, d - f, a, d - f, a + l,
            e, b - f, e + l, b - f, e + f, b - l, e + f, b,
            d - l, b - f, d, b - f, d - f, b - l, d - f, b), tinta)
    }
}

@SuppressLint("ViewConstructor")
open class Texto(c: Context, protected val u: Int, corpo: Float = 12f) : TextView(c) {
    init {
        typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        includeFontPadding = false
        setTextSize(TypedValue.COMPLEX_UNIT_PX, corpo * u)
        setTextColor(Cores.BRANCO)
    }
}

/** Opção do menu. A escolhida ([isActivated]) fica laranja, com uma barra de brasa atrás. */
@SuppressLint("ViewConstructor")
class Opcao(c: Context, u: Int) : Texto(c, u, 13f) {
    private val tinta = Paint()

    init {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        isFocusable = true
        isClickable = true
        background = null
        defaultFocusHighlightEnabled = false
        gravity = Gravity.CENTER_VERTICAL
        setPadding(9 * u, 0, 9 * u, 0)
    }

    override fun onSizeChanged(w: Int, h: Int, wAntes: Int, hAntes: Int) {
        super.onSizeChanged(w, h, wAntes, hAntes)
        tinta.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, Cores.BRASA, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        setTextColor(if(!isEnabled) Cores.APAGADO else if(isActivated || isPressed) Cores.DESTAQUE else Cores.BRANCO)
    }

    override fun onDraw(c: Canvas) {
        if(isActivated) {
            tinta.alpha = if(!isEnabled) 60 else if(isPressed) 230 else 150
            c.drawRect(0f, height * .1f, width.toFloat(), height * .9f, tinta)
        }
        super.onDraw(c)
    }
}
