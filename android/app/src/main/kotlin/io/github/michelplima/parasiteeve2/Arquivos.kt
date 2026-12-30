package io.github.michelplima.parasiteeve2

import android.content.Context
import java.io.File

/**
 * Pasta de dados do jogo: Android/data/<app>/files, com pe2.toml, discs/, memcards/, mods/ e o log. Acessível por USB
 * para backup dos saves.
 */
object Arquivos {
    fun pasta(c: Context): File = c.getExternalFilesDir(null) ?: c.filesDir

    /** O log da última partida. */
    fun log(c: Context) = File(pasta(c), "pe2.log")

    /** O erro que encerrou a última partida, para o launcher mostrar. */
    fun erro(c: Context) = File(pasta(c), "ultimo_erro.txt")
}
