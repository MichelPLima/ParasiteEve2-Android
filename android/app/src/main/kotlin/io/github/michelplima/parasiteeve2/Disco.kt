package io.github.michelplima.parasiteeve2

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Os dois discos do jogo, em files/discs/, em .chd ou .bin (o motor lê os dois). Um .pbp vira .bin. Quem diz qual é
 * cada um é o motor, pelo executável do disco. Os traduzidos para o português também servem.
 */
object Disco {
    /** O que veio dos arquivos escolhidos: os discos que ficaram prontos e, se algum não serviu, por quê. */
    class Resultado(val prontos: Set<Int>, val problema: String?)

    private class Recusado(val mensagem: Int) : IOException()

    private fun pasta(c: Context) = File(Arquivos.pasta(c), "discs")

    /** O arquivo que o motor abre para o disco [n], ou null se falta. */
    fun arquivo(c: Context, n: Int): File? =
        listOf("chd", "cue").map { File(pasta(c), "disc$n.$it") }.firstOrNull { it.isFile }

    fun temPortugues(c: Context, n: Int) = File(pasta(c), "disc$n.pt").exists()

    fun importar(c: Context, uris: List<Uri>, progresso: (Int) -> Unit): Resultado {
        val prontos = sortedSetOf<Int>()
        var problema: Int? = null
        val tamanhos = uris.map { u -> c.contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length } ?: -1L }
        val total = tamanhos.sumOf { it.coerceAtLeast(0) }.coerceAtLeast(1)
        var antes = 0L
        for((i, uri) in uris.withIndex()) {
            val fonte = c.contentResolver.openInputStream(uri) ?: throw IOException("openInputStream")
            val contador = Contador(fonte) { lidos -> progresso(((antes + lidos) * 1000 / total).toInt()) }
            try {
                BufferedInputStream(contador, 1 shl 16).use { e ->
                    if(espiar(e).take(4) == PBP) importarPbp(c, uri, prontos) { lidos -> progresso(((antes + lidos) * 1000 / total).toInt()) }
                    else importarUm(c, e, tamanhos[i], prontos)
                }
            } catch(e: Recusado) {
                // O .cue ao lado do .bin não faz falta: só é um problema se veio sozinho
                if(e.mensagem != R.string.disco_cue || uris.size == 1) problema = e.mensagem
            }
            antes += tamanhos[i].coerceAtLeast(0)
        }
        return Resultado(prontos, problema?.let { c.getString(it) })
    }

    private fun importarUm(c: Context, e: BufferedInputStream, tamanho: Long, prontos: MutableSet<Int>) {
        val inicio = espiar(e)
        fun comeca(vararg b: Int) = b.indices.all { i -> i < inicio.size && inicio[i] == b[i].toByte() }
        when {
            extensao(inicio) != null -> prontos += guardar(c, e, tamanho)
            comeca(0x50, 0x4B, 0x03, 0x04) -> {
                val zip = ZipInputStream(e)
                var achou = false
                while(true) {
                    val item = zip.nextEntry ?: break
                    if(item.isDirectory) continue
                    val dentro = BufferedInputStream(zip, 1 shl 16)
                    if(extensao(espiar(dentro)) == null) continue
                    prontos += guardar(c, dentro, item.size)
                    achou = true
                }
                if(!achou) throw Recusado(R.string.disco_errado)
            }
            comeca(0x52, 0x61, 0x72, 0x21) || comeca(0x37, 0x7A, 0xBC, 0xAF) -> throw Recusado(R.string.disco_compactado)
            comeca(0x46, 0x49, 0x4C, 0x45) -> throw Recusado(R.string.disco_cue) // "FILE"
            else -> throw Recusado(R.string.disco_errado)
        }
    }

    /** Um .pbp pode ter os dois discos. Precisa saltar pelo arquivo, por isso não serve dentro de um .zip. */
    private fun importarPbp(c: Context, uri: Uri, prontos: MutableSet<Int>, aoLer: (Long) -> Unit) {
        val fd = c.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("openFileDescriptor")
        ParcelFileDescriptor.AutoCloseInputStream(fd).use { f ->
            val pbp = try { Pbp(f.channel) } catch(e: IOException) { throw Recusado(R.string.disco_errado) }
            for(disco in pbp.discos) pbp.abrir(disco, aoLer).use { setores ->
                val e = BufferedInputStream(setores, 1 shl 16)
                if(extensao(espiar(e)) == null) throw Recusado(R.string.disco_errado)
                prontos += guardar(c, e, setores.tamanho)
            }
        }
    }

    /** "chd", "bin" (setores crus de 2352 bytes) ou null, pelos primeiros 16 bytes. */
    fun extensao(inicio: ByteArray): String? = when {
        inicio.size < 16 -> null
        String(inicio, 0, 8, Charsets.ISO_8859_1) == "MComprHD" -> "chd"
        inicio[0].toInt() == 0 && (1..10).all { inicio[it] == 0xFF.toByte() } && inicio[11].toInt() == 0 -> "bin"
        else -> null
    }

    private fun espiar(e: BufferedInputStream): ByteArray {
        e.mark(32)
        val b = ByteArray(16)
        var n = 0
        while(n < b.size) { val lido = e.read(b, n, b.size - n); if(lido < 0) break; n += lido }
        e.reset()
        return b.copyOf(n)
    }

    /** Copia, confere com o motor e só então dá o nome final. Devolve o número do disco. */
    private fun guardar(c: Context, e: BufferedInputStream, tamanho: Long): Int {
        val tipo = extensao(espiar(e))!!
        if(tamanho > MAIOR) throw Recusado(R.string.disco_errado)
        val pasta = pasta(c).apply { mkdirs() }
        val temp = File(pasta, "importing.$tipo")
        val folha = File(pasta, "importing.cue")
        val espaco = (if(tamanho > 0) tamanho else MAIOR) + (64L shl 20)
        if(espaco > StatFs(pasta.path).availableBytes) throw Recusado(R.string.sem_espaco)
        try {
            temp.outputStream().use { saida ->
                val b = ByteArray(1 shl 18)
                var total = 0L
                while(true) {
                    val n = e.read(b)
                    if(n < 0) break
                    total += n
                    if(total > MAIOR) throw Recusado(R.string.disco_errado)
                    saida.write(b, 0, n)
                }
            }
            if(tipo == "bin") folha.writeText(cue(temp.name))
            val disco = Ponte.qualDisco((if(tipo == "bin") folha else temp).path)
            val n = when(disco.firstOrNull()) {
                '1' -> 1
                '2' -> 2
                '?' -> throw Recusado(R.string.disco_errado)
                else -> throw Recusado(R.string.disco_cortado)
            }
            for(antigo in listOf("chd", "cue", "bin", "pt")) File(pasta, "disc$n.$antigo").delete()
            val final = File(pasta, "disc$n.$tipo")
            if(!temp.renameTo(final)) throw IOException(final.name)
            if(disco.endsWith("pt")) File(pasta, "disc$n.pt").createNewFile()
            if(tipo == "bin") File(pasta, "disc$n.cue").writeText(cue(final.name))
            return n
        } finally {
            temp.delete()
            folha.delete()
        }
    }

    private fun cue(bin: String) = "FILE \"$bin\" BINARY\n  TRACK 01 MODE2/2352\n    INDEX 01 00:00:00\n"

    private class Contador(private val e: InputStream, private val aoLer: (Long) -> Unit) : InputStream() {
        private var total = 0L
        override fun read(): Int = e.read().also { if(it >= 0) aoLer(++total) }
        override fun read(b: ByteArray, de: Int, n: Int): Int =
            e.read(b, de, n).also { if(it > 0) { total += it; aoLer(total) } }
        override fun close() = e.close()
    }

    private val PBP = listOf<Byte>(0, 0x50, 0x42, 0x50)
    private const val MAIOR = 800L shl 20 // mais que isto não é um CD
}
