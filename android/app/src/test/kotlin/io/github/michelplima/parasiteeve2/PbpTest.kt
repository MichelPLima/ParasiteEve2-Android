package io.github.michelplima.parasiteeve2

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PbpTest {
    private fun disco(blocos: List<ByteArray>): ByteArray {
        val b = ByteBuffer.allocate(0x100000 + blocos.size * Pbp.BLOCO).order(ByteOrder.LITTLE_ENDIAN)
        b.put("PSISOIMG0000".toByteArray())
        var onde = 0
        for((i, bloco) in blocos.withIndex()) {
            val z = ByteArray(Pbp.BLOCO * 2)
            val n = Deflater(9, true).run { setInput(bloco); finish(); deflate(z) }
            val dados = if(n < Pbp.BLOCO) z.copyOf(n) else bloco
            b.putInt(0x4000 + i * 32, onde).putShort(0x4004 + i * 32, dados.size.toShort())
            b.position(0x100000 + onde)
            b.put(dados)
            onde += dados.size
        }
        return b.array().copyOf(0x100000 + onde)
    }

    private fun <T> comArquivo(psar: ByteArray, usar: (Pbp) -> T): T {
        val f = File.createTempFile("pe2", ".pbp")
        try {
            val cabeca = ByteBuffer.allocate(0x100).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 0x50425000).putInt(0x24, 0x100)
            f.writeBytes(cabeca.array() + psar)
            return RandomAccessFile(f, "r").use { usar(Pbp(it.channel)) }
        } finally {
            f.delete()
        }
    }

    private val repetido = ByteArray(Pbp.BLOCO) { (it % 7).toByte() } // comprime
    private val sorteado = Random(1).nextBytes(Pbp.BLOCO)             // não comprime

    @Test fun umDisco() = comArquivo(disco(listOf(repetido, sorteado, repetido))) { p ->
        assertEquals(1, p.discos.size)
        val s = p.abrir(p.discos[0])
        assertEquals(3L * Pbp.BLOCO, s.tamanho)
        assertArrayEquals(repetido + sorteado + repetido, s.readBytes())
    }

    @Test fun doisDiscos() {
        val a = disco(listOf(repetido))
        val b = disco(listOf(sorteado, repetido))
        val cabeca = ByteBuffer.allocate(0x8000).order(ByteOrder.LITTLE_ENDIAN)
        cabeca.put("PSTITLEIMG000000".toByteArray())
        cabeca.putInt(0x200, 0x8000).putInt(0x204, 0x8000 + a.size)
        comArquivo(cabeca.array() + a + b) { p ->
            assertEquals(2, p.discos.size)
            assertArrayEquals(repetido, p.abrir(p.discos[0]).readBytes())
            assertArrayEquals(sorteado + repetido, p.abrir(p.discos[1]).readBytes())
        }
    }

    @Test fun outroArquivo() { assertThrows(IOException::class.java) { comArquivo(ByteArray(0x200)) { } } }

    @Test fun cortado() { assertThrows(IOException::class.java) {
        val inteiro = disco(listOf(sorteado, sorteado))
        comArquivo(inteiro.copyOf(inteiro.size - 100)) { p -> p.abrir(p.discos[0]).readBytes() }
    } }
}
