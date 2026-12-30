package io.github.michelplima.parasiteeve2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import kotlin.math.max

/** Cores do Parasite Eve II: preto, o verde-água dos traços da tela de título e o verde-escuro dos menus. */
object Cores {
    val BRANCO = Color.rgb(0xEC, 0xF4, 0xF1)
    val APAGADO = Color.rgb(0x5F, 0x8F, 0x86)
    val ROTULO = Color.rgb(0x58, 0xC8, 0xBC)
    val DESTAQUE = Color.rgb(0xB8, 0xFF, 0xEC)
    val ALERTA = Color.rgb(0xFF, 0xC4, 0x5C)
    val AGUA = Color.rgb(0x2F, 0xB5, 0x9E)
    val AGUA_CLARA = Color.rgb(0x6A, 0xF0, 0xD6)
    val AGUA_ESCURA = Color.rgb(0x0C, 0x54, 0x4A)
    val FUNDO = Color.BLACK
}

abstract class Desenho : Drawable() {
    protected val tinta = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filtro: ColorFilter?) {}
    @Deprecated("Exigido pela classe base")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** O fundo da tela: preto, com um clarão verde-água muito fraco por trás do título. */
class Fundo : Desenho() {
    override fun draw(c: Canvas) {
        c.drawColor(Cores.FUNDO)
        tinta.shader = RadialGradient(bounds.exactCenterX(), bounds.height() * .2f, max(1f, bounds.width() * .5f),
            intArrayOf(Color.rgb(0x05, 0x26, 0x21), Color.rgb(0x02, 0x0E, 0x0C), Color.TRANSPARENT), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(bounds, tinta)
    }
}

/** Painel verde-escuro com linhas finas de monitor, borda verde-água e dois cantos cortados. [u] é a unidade de medida da tela inicial. */
class Janela(private val u: Int) : Desenho() {
    private val forma = Path()

    override fun onBoundsChange(b: Rect) {
        val f = .5f * u
        val k = 7f * u
        forma.rewind()
        forma.moveTo(b.left + f, b.top + f)
        forma.lineTo(b.right - k, b.top + f)
        forma.lineTo(b.right - f, b.top + k)
        forma.lineTo(b.right - f, b.bottom - f)
        forma.lineTo(b.left + k, b.bottom - f)
        forma.lineTo(b.left + f, b.bottom - k)
        forma.close()
    }

    override fun draw(c: Canvas) {
        val b = bounds
        tinta.style = Paint.Style.FILL
        tinta.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), Color.argb(0xE6, 0x0A, 0x2E, 0x28),
            Color.argb(0xE6, 0x03, 0x12, 0x10), Shader.TileMode.CLAMP)
        c.drawPath(forma, tinta)
        tinta.shader = null
        c.save()
        c.clipPath(forma)
        tinta.color = Color.argb(0x12, 0x6A, 0xF0, 0xD6)
        var y = b.top + 2f * u
        while(y < b.bottom) {
            c.drawRect(b.left.toFloat(), y, b.right.toFloat(), y + .5f * u, tinta)
            y += 2f * u
        }
        c.restore()
        tinta.style = Paint.Style.STROKE
        tinta.strokeWidth = .7f * u
        tinta.color = Color.rgb(0x1E, 0x7A, 0x6B)
        c.drawPath(forma, tinta)
        // Um trecho mais claro no alto, como nos painéis do jogo
        tinta.strokeWidth = 1.4f * u
        tinta.color = Cores.AGUA_CLARA
        c.drawLine(b.left.toFloat(), b.top + .7f * u, b.left + 22f * u, b.top + .7f * u, tinta)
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

/** Opção do menu. A escolhida ([isActivated]) fica clara, sobre uma barra verde-água com um marcador na ponta. */
@SuppressLint("ViewConstructor")
class Opcao(c: Context, u: Int) : Texto(c, u, 13f) {
    private val tinta = Paint()
    private val marca = Paint().apply { color = Cores.AGUA_CLARA }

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
        tinta.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, Cores.AGUA, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        setTextColor(if(!isEnabled) Cores.APAGADO else if(isActivated || isPressed) Cores.DESTAQUE else Cores.BRANCO)
    }

    override fun onDraw(c: Canvas) {
        if(isActivated) {
            tinta.alpha = if(!isEnabled) 60 else if(isPressed) 230 else 150
            c.drawRect(0f, height * .1f, width.toFloat(), height * .9f, tinta)
            c.drawRect(0f, height * .1f, 1.6f * u, height * .9f, marca)
        }
        super.onDraw(c)
    }
}
