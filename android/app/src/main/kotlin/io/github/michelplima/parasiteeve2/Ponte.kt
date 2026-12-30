package io.github.michelplima.parasiteeve2

import android.view.Surface

/** Funções nativas de android/native/src/app.rs. */
object Ponte {
    init { System.loadLibrary("pe2") }

    // Origens dos botões e eixos
    const val CONTROLE = 0
    const val TELA = 1

    // Botões, na ordem de gilrs::Button
    const val XIS = 0
    const val BOLA = 1
    const val TRIANGULO = 2
    const val QUADRADO = 3
    const val L1 = 6
    const val L2 = 7
    const val R1 = 8
    const val R2 = 9
    const val SELECT = 10
    const val START = 11
    const val L3 = 13
    const val R3 = 14
    const val CIMA = 15
    const val BAIXO = 16
    const val ESQUERDA = 17
    const val DIREITA = 18

    /** Recebe o motivo ("quit", "restart" ou "error") e o texto do erro quando o jogo termina, na thread dele. */
    @Volatile var aoTerminar: ((String, String) -> Unit)? = null

    @JvmStatic @Suppress("unused") // chamada pela biblioteca
    fun fim(motivo: String, texto: String) { aoTerminar?.invoke(motivo, texto) }

    /** "1" ou "2" (com "pt" depois, se for o traduzido), "?<executável>" se for de outro jogo ou "!<erro>". */
    @JvmStatic external fun qualDisco(caminho: String): String
    /** Grava discos e idioma no pe2.toml. "" ou "!<erro>". */
    @JvmStatic external fun configurar(pasta: String, disco1: String, disco2: String, idioma: String): String
    /** Instala um mod .zip. Devolve o nome dele ou "!<erro>". */
    @JvmStatic external fun instalarMod(pasta: String, zip: String): String

    @JvmStatic external fun iniciar(pasta: String)
    /** Só volta quando a superfície anterior não está mais em uso. */
    @JvmStatic external fun superficie(superficie: Surface?)
    @JvmStatic external fun tamanho(largura: Int, altura: Int)
    @JvmStatic external fun botao(origem: Int, botao: Int, apertado: Boolean)
    /** 0 a 3: x e y dos analógicos esquerdo e direito (para cima é positivo); 4 e 5: L2 e R2. */
    @JvmStatic external fun eixo(origem: Int, eixo: Int, valor: Float)
    @JvmStatic external fun soltar(origem: Int)
    /** Motor grande nos bits 8 a 15, pequeno nos bits 0 a 7. */
    @JvmStatic external fun vibracao(): Int
    @JvmStatic external fun pausar(sim: Boolean)
    /** Pede o menu de pausa do jogo; true se ele não pode abrir agora (filmes, abertura). */
    @JvmStatic external fun menu(): Boolean
}
