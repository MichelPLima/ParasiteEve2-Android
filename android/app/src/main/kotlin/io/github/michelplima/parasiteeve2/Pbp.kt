package io.github.michelplima.parasiteeve2

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * EBOOT.PBP, o formato do PSP para jogos de PlayStation: um ou vários discos no mesmo arquivo, em blocos de 16 setores
 * crus, comprimidos ou não. Os comprados na loja da Sony são cifrados e não servem.
 */
class Pbp(private val arquivo: FileChannel) {
    /** Onde começa cada disco, na ordem do arquivo. */
    val discos: List<Long>

    init {
        val psar = ler(0x24, 4).int.toLong() and 0xFFFFFFFFL
        val inicios = when(texto(psar, 12)) {
            "PSISOIMG0000" -> listOf(0L)
            "PSTITLEIMG00" -> ler(psar + 0x200, 20).let { b -> List(5) { b.int.toLong() and 0xFFFFFFFFL } }.filter { it != 0L }
            else -> throw IOException("PBP")
        }
        discos = inicios.map { psar + it }.filter { texto(it, 12) == "PSISOIMG0000" }
    }

    /** Os setores de 2352 bytes de um disco, do começo ao fim. [aoLer] recebe a posição no arquivo. */
    fun abrir(disco: Long, aoLer: (Long) -> Unit = {}): Setores {
        val tabela = ler(disco + 0x4000, 0x100000 - 0x4000)
        val blocos = ArrayList<Pair<Long, Int>>()
        while(tabela.remaining() >= 32) {
            val onde = tabela.getInt(tabela.position()).toLong() and 0xFFFFFFFFL
            val tamanho = tabela.getShort(tabela.position() + 4).toInt() and 0xFFFF
            if(tamanho == 0) break
            if(tamanho > BLOCO) throw IOException("PBP")
            blocos += disco + 0x100000 + onde to tamanho
            tabela.position(tabela.position() + 32)
        }
        return Setores(blocos, aoLer)
    }

    inner class Setores(private val blocos: List<Pair<Long, Int>>, private val aoLer: (Long) -> Unit) : InputStream() {
        val tamanho = blocos.size.toLong() * BLOCO
        private val dados = ByteArray(BLOCO)
        private var usado = BLOCO
        private var proximo = 0
        private val inflater = Inflater(true)

        private fun encher(): Boolean {
            if(usado < BLOCO) return true
            val (onde, n) = blocos.getOrNull(proximo) ?: return false
            val b = ler(onde, n)
            if(n == BLOCO) b.get(dados)
            else try {
                inflater.reset()
                inflater.setInput(b.array(), 0, n)
                var feito = 0
                while(feito < BLOCO) {
                    val k = inflater.inflate(dados, feito, BLOCO - feito)
                    if(k == 0) throw IOException("PBP")
                    feito += k
                }
            } catch(e: DataFormatException) {
                throw IOException(e)
            }
            proximo++
            usado = 0
            aoLer(onde + n)
            return true
        }

        override fun read(): Int = if(encher()) dados[usado++].toInt() and 0xFF else -1

        override fun read(b: ByteArray, de: Int, n: Int): Int {
            if(n == 0) return 0
            if(!encher()) return -1
            val k = minOf(n, BLOCO - usado)
            System.arraycopy(dados, usado, b, de, k)
            usado += k
            return k
        }

        override fun close() = inflater.end()
    }

    private fun texto(onde: Long, n: Int) = String(ler(onde, n).array(), Charsets.ISO_8859_1)

    private fun ler(onde: Long, n: Int): ByteBuffer {
        val b = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
        while(b.hasRemaining()) if(arquivo.read(b, onde + b.position()) <= 0) throw IOException("PBP")
        b.flip()
        return b
    }

    companion object {
        const val BLOCO = 16 * 2352
    }
}
