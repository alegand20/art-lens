package it.artlens.mobile.measure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Invented datasets: the photos are only some bytes. */
class DatasetTest {
    @get:Rule
    val temporary = TemporaryFolder()
    private val folder get() = File(temporary.root, "dataset")

    private val onSite = """{"mode":"on_site","location":{"lat":41.89,"lon":12.49,"accuracy_m":12},"heading_deg":111,"heading_accuracy_deg":18,"language":"en"}"""
    private val picture = """{"mode":"image_only","location":null,"heading_deg":null,"heading_accuracy_deg":null,"language":"en"}"""

    private fun files(version: String = "1.1.0") = mapOf(
        "README.md" to "dataset_version: $version\n\n# Invented".encodeToByteArray(),
        "ground_truth.csv" to "sample_id,artwork_id\nT1,wd:Q1".encodeToByteArray(),
        "sources.csv" to "sample_id,title,sha256\nT1,\"A, \"\"quoted\"\" title\",${photo(1).sha256()}\nT2,Other,${photo(2).sha256()}\n".encodeToByteArray(),
        "images/T2.jpg" to photo(2),
        "images/T1.jpg" to photo(1),
        "metadata/T1.json" to onSite.encodeToByteArray(),
        "metadata/T2.json" to picture.encodeToByteArray(),
    )

    private fun photo(number: Int) = byteArrayOf(-1, -40, number.toByte())

    private fun zip(files: Map<String, ByteArray>): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            files.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
            }
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }

    private fun import(files: Map<String, ByteArray>) = importDataset(zip(files), folder)

    @Test
    fun `the photos are in order, with the position as the sensors would give it`() {
        val dataset = import(files())
        assertEquals("1.1.0", dataset.version)
        assertEquals(listOf("T1", "T2"), dataset.samples.map { it.id })
        val (first, second) = dataset.samples
        assertEquals("300 m and the error", 312.0, first.area!!.radiusM, 0.0)
        assertTrue("never a real position", first.area!!.simulated)
        assertEquals(111.0, first.heading!!.degrees, 0.0)
        assertNull(second.area)
        assertNull(second.heading)
        assertEquals("the same after a restart", dataset.id, readDataset(folder)!!.id)
    }

    @Test
    fun `the answers never reach the phone`() {
        import(files())
        val kept = folder.walk().filter { it.isFile }.map { it.name }.toSet()
        assertEquals(setOf("dataset.json", "T1.jpg", "T2.jpg", "T1.json", "T2.json"), kept)
    }

    @Test
    fun `everything inside one folder, with the hidden files of the Mac, is the same dataset`() {
        val id = import(files()).id
        val onMac = files().mapKeys { "ArtLens-Dataset/${it.key}" } + ("__MACOSX/ArtLens-Dataset/images/._T1.jpg" to byteArrayOf(0))
        assertEquals(id, import(onMac).id)
    }

    @Test
    fun `other metadata are another dataset, also with the same version`() {
        val id = import(files()).id
        assertNotEquals(id, import(files() + ("metadata/T1.json" to onSite.replace("111", "112").encodeToByteArray())).id)
    }

    @Test
    fun `a wrong ZIP is refused and the old dataset stays`() {
        val id = import(files()).id
        val wrong = mapOf(
            "changed photo" to files() + ("images/T1.jpg" to photo(9)),
            "missing photo" to files() - "images/T1.jpg",
            "missing metadata" to files() - "metadata/T2.json",
            "photo without checksum" to files() + ("images/T3.jpg" to photo(3)) + ("metadata/T3.json" to picture.encodeToByteArray()),
            "no version" to files() + ("README.md" to byteArrayOf()),
            "no checksums" to files() - "sources.csv",
            "position missing" to files() + ("metadata/T1.json" to picture.replace("image_only", "on_site").encodeToByteArray()),
            "position not expected" to files() + ("metadata/T1.json" to onSite.replace("on_site", "image_only").encodeToByteArray()),
            "metadata not readable" to files() + ("metadata/T1.json" to "{}".encodeToByteArray()),
            "another file" to mapOf("photo.jpg" to photo(1)),
        )
        wrong.forEach { (what, files) ->
            assertThrows(what, DatasetException::class.java) { import(files) }
            assertEquals(what, id, readDataset(folder)!!.id)
        }
    }

    @Test
    fun `a name in the ZIP cannot write outside the folder`() {
        import(files() + ("../outside/images/../../T9.jpg" to photo(9)) + ("../images/T9.jpg/../../T9.jpg" to photo(9)))
        assertEquals(listOf("dataset"), temporary.root.list()!!.toList())
    }

    @Test
    fun `no dataset yet`() = assertNull(readDataset(folder))
}
