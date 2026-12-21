package com.vpr.screenlate.dictionary.api.registry

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadingIndexTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun written(builder: ReadingIndex.Builder): ReadingIndex {
        val file = File(folder.root, "reading_index.bin")
        builder.write(file)
        return ReadingIndex.read(file)
    }

    @Test
    fun `finds the words of a key and nothing for others`() {
        val index = written(
            ReadingIndex.Builder().apply {
                add("你好", "nihao")
                add("图书馆", "tushuguan")
                add("圖書館", "tushuguan")
                add("OK", null)
            },
        )

        assertThat(index.size).isEqualTo(2)
        assertThat(index.find("nihao")).containsExactly("你好")
        assertThat(index.find("tushuguan")).containsExactly("图书馆", "圖書館")
        assertThat(index.find("ok")).isEmpty()
        assertThat(index.find("")).isEmpty()
    }

    @Test
    fun `characters in more words come first, a word lists once`() {
        val index = written(
            ReadingIndex.Builder().apply {
                add("㑊", "yi")
                add("意", "yi")
                add("意", "yi")
                add("一", "yi")
                add("一些", "yixie")
                add("一定", "yiding")
                add("意思", "yisi")
            },
        )

        assertThat(index.find("yi")).containsExactly("一", "意", "㑊").inOrder()
    }

    @Test
    fun `a word is as common as its rarest character`() {
        val index = written(
            ReadingIndex.Builder().apply {
                add("市", "shi")
                add("市场", "shichang")
                add("市长", "shizhang")
                add("城市", "chengshi")
                add("事", "shi")
                add("事实", "shishi")
                add("实", "shi")
                add("实时", "shishi")
                add("时", "shi")
            },
        )

        // The rarest characters of 事实 (事) and 实时 (时) are in two words each: a tie, which goes by text.
        assertThat(index.find("shishi")).containsExactly("事实", "实时").inOrder()
        assertThat(index.find("shi").first()).isEqualTo("市")
    }

    @Test
    fun `an empty builder has nothing to write`() {
        assertThat(ReadingIndex.Builder().apply { add("OK", null) }.isEmpty).isTrue()
    }

    @Test
    fun `a file of another kind is refused`() {
        val file = folder.newFile().apply { writeBytes(ByteArray(16) { 7 }) }
        assertThrows(IOException::class.java) { ReadingIndex.read(file) }
        val short = folder.newFile().apply { writeBytes(ByteArray(3)) }
        assertThrows(IOException::class.java) { ReadingIndex.read(short) }
    }

    @Test
    fun `streaming write cleans up temp files and preserves many reading buckets`() {
        val builder = ReadingIndex.Builder()
        repeat(5_000) { i ->
            builder.add("词$i", "key${i % 1000}")
        }
        val file = File(folder.root, "large_reading_index.bin")
        builder.write(file)
        assertThat(folder.root.list()?.toList()).containsExactly("large_reading_index.bin")
        val index = ReadingIndex.read(file)
        assertThat(index.size).isEqualTo(1_000)
        assertThat(index.find("key42")).containsExactly("词42", "词1042", "词2042", "词3042", "词4042")
    }

    @Test
    fun `writing an empty builder creates a readable zero-entry index`() {
        val index = written(ReadingIndex.Builder())
        assertThat(index.size).isEqualTo(0)
        assertThat(index.find("x")).isEmpty()
    }

    @Test
    fun `calling write twice on a builder throws IllegalStateException`() {
        val builder = ReadingIndex.Builder().apply { add("好", "hao") }
        val file = File(folder.root, "once.bin")
        builder.write(file)
        assertThrows(IllegalStateException::class.java) { builder.write(file) }
    }

    @Test
    fun `write failure leaves no temporary files behind`() {
        val targetDir = folder.newFolder("non-empty-dir").apply {
            File(this, "keep.txt").writeText("keep")
        }
        val builder = ReadingIndex.Builder().apply { add("好", "hao") }
        assertThrows(IOException::class.java) { builder.write(targetDir) }
        val leftovers = folder.root.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertThat(leftovers).isEmpty()
    }

    @Test
    fun `corrupt negative word offset throws IOException instead of IndexOutOfBoundsException`() {
        val builder = ReadingIndex.Builder().apply { add("好", "hao") }
        val file = File(folder.root, "corrupt.bin")
        builder.write(file)
        val bytes = file.readBytes()
        // First offset sits after MAGIC (4), count (4), and 1 hash (8) => byte 16.
        bytes[16] = 0xFF.toByte()
        bytes[17] = 0xFF.toByte()
        bytes[18] = 0xFF.toByte()
        bytes[19] = 0xFF.toByte()
        file.writeBytes(bytes)
        val index = ReadingIndex.read(file)
        assertThrows(IOException::class.java) { index.find("hao") }
    }
}
