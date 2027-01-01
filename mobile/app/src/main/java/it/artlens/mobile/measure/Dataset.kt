package it.artlens.mobile.measure

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.PhonePosition
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.location.searchArea
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.search.MAX_UPLOAD_BYTES
import it.artlens.mobile.search.MeasuredPointDto
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.time.Duration
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One photo with the position and the direction that the phone must pretend to have. Nothing here says which artwork it is.
 *
 * @property area null for `image_only`.
 */
class Sample(val id: String, val image: File, val area: SearchArea?, val heading: Heading?)

/** @property id changes when any photo or any metadata changes, whatever [version] says. */
class Dataset(val version: String, val id: String, val samples: List<Sample>)

/** The message says what is wrong in the file, in English: it is for who prepares the dataset. */
class DatasetException(message: String) : IOException(message)

/** `metadata/ID.json`: what the sensors of the phone would say. */
@Serializable
private data class SampleMetadataDto(
    val mode: String,
    val location: MeasuredPointDto?,
    @SerialName("heading_deg") val headingDeg: Double?,
    @SerialName("heading_accuracy_deg") val headingAccuracyDeg: Double?,
    val language: String,
)

@Serializable
private data class DatasetInfo(val version: String, val id: String)

/**
 * Reads the ZIP of the dataset, also when everything is inside one folder, and replaces the one in [folder].
 *
 * `ground_truth.csv` is never read, and of `sources.csv` only the checksums are used and nothing is kept: the app that is
 * measured cannot know the answers.
 *
 * @throws DatasetException when something is missing or wrong. Then the old dataset stays.
 */
fun importDataset(zip: InputStream, folder: File): Dataset {
    val new = File(folder.path + ".new")
    new.deleteRecursively()
    try {
        listOf(IMAGES, METADATA).forEach { File(new, it).mkdirs() }
        val texts = unpack(zip, new)
        val version = Regex("""^dataset_version:\s*(\S+)""", RegexOption.MULTILINE).find(texts["README.md"].orEmpty())?.groupValues?.get(1)
            ?: throw DatasetException("README.md does not say the dataset_version")
        val checksums = checksums(texts["sources.csv"] ?: throw DatasetException("sources.csv is missing"))
        File(new, INFO).writeText(contractJson.encodeToString(DatasetInfo(version, check(new, checksums))))
        // Also the metadata are checked before the old dataset is deleted.
        readDataset(new)
        folder.deleteRecursively()
        if (!new.renameTo(folder)) throw IOException("Cannot save the dataset")
        return readDataset(folder) ?: throw IOException("Cannot read the saved dataset")
    } finally {
        new.deleteRecursively()
    }
}

/** The names come from the patterns and never from the ZIP, so no file can be written elsewhere. @return the text files. */
private fun unpack(zip: InputStream, folder: File): Map<String, String> {
    val texts = mutableMapOf<String, String>()
    val seen = mutableSetOf<String>()
    ZipInputStream(zip).use { input ->
        generateSequence { input.nextEntry }.filter { !it.isDirectory }.forEach { entry ->
            val name = WANTED.find(entry.name)?.groupValues?.get(1) ?: return@forEach
            if (!seen.add(name)) throw DatasetException("$name is there twice")
            if (seen.size > MAX_FILES) throw DatasetException("Too many files")
            val bytes = input.readNBytesAtMost(MAX_UPLOAD_BYTES) ?: throw DatasetException("$name is too large")
            if ('/' in name) File(folder, name).writeBytes(bytes) else texts[name] = bytes.decodeToString()
        }
    }
    return texts
}

/** Null when there is more. */
private fun InputStream.readNBytesAtMost(limit: Int): ByteArray? {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = read(buffer)
        if (count < 0) return bytes.toByteArray()
        bytes.write(buffer, 0, count)
        if (bytes.size() > limit) return null
    }
}

private fun checksums(sources: String): Map<String, String> {
    val rows = parseCsv(sources.removePrefix("\uFEFF"))
    val id = rows.firstOrNull()?.indexOf("sample_id") ?: -1
    val checksum = rows.firstOrNull()?.indexOf("sha256") ?: -1
    if (id < 0 || checksum < 0) throw DatasetException("sources.csv has no sample_id or no sha256")
    return rows.drop(1).filter { it.size > maxOf(id, checksum) }.associate { it[id] to it[checksum] }
}

/** @return the id of the dataset. */
private fun check(folder: File, checksums: Map<String, String>): String {
    val images = File(folder, IMAGES).listFiles().orEmpty().associateBy { it.nameWithoutExtension }.toSortedMap()
    val metadata = File(folder, METADATA).listFiles().orEmpty().associateBy { it.nameWithoutExtension }
    if (images.isEmpty()) throw DatasetException("There are no photos in images/")
    val incomplete = (images.keys + metadata.keys + checksums.keys) - images.keys.intersect(metadata.keys).intersect(checksums.keys)
    if (incomplete.isNotEmpty()) throw DatasetException("Photo, metadata or checksum missing for ${incomplete.sorted().joinToString()}")
    val lines = images.map { (id, image) ->
        val checksum = image.readBytes().sha256()
        if (checksum != checksums[id]) throw DatasetException("The photo $id is not the one described in sources.csv")
        "$id $checksum ${metadata.getValue(id).readBytes().sha256()}"
    }
    return lines.joinToString("\n").encodeToByteArray().sha256()
}

/** Null when no dataset was imported. */
fun readDataset(folder: File): Dataset? {
    val info = File(folder, INFO).takeIf { it.exists() } ?: return null
    val (version, id) = contractJson.decodeFromString<DatasetInfo>(info.readText())
    val images = File(folder, IMAGES).listFiles().orEmpty().sortedBy { it.name }
    return Dataset(version, id, images.map { sample(it, File(folder, "$METADATA/${it.nameWithoutExtension}.json").readText()) })
}

private fun sample(image: File, metadata: String): Sample {
    val id = image.nameWithoutExtension
    val data = try {
        contractJson.decodeFromString<SampleMetadataDto>(metadata)
    } catch (e: IllegalArgumentException) {
        throw DatasetException("The metadata of $id cannot be read: ${e::class.simpleName}")
    }
    val location = data.location
    val valid = when (data.mode) {
        CaptureMode.ON_SITE.contractName -> location?.accuracyM != null && location.lat in -90.0..90.0 && location.lon in -180.0..180.0
        CaptureMode.IMAGE_ONLY.contractName -> location == null && data.headingDeg == null
        else -> false
    }
    // The app always asks for English.
    if (!valid || data.language != "en") throw DatasetException("The metadata of $id are wrong")
    // The same rules of a real position: one with a big error becomes image_only.
    val area = location?.let {
        PhonePosition(PointDto(it.lat, it.lon), it.accuracyM!!, Duration.ZERO, simulated = true).searchArea(now = Duration.ZERO)
    }
    return Sample(id, image, area, data.headingDeg?.takeIf { area != null }?.let { Heading(it, data.headingAccuracyDeg) })
}

internal fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

private const val IMAGES = "images"
private const val METADATA = "metadata"
private const val INFO = "dataset.json"
private const val MAX_FILES = 1_000
private val WANTED = Regex("""^(?:[^/]+/)?(images/[A-Za-z0-9_-]+\.jpg|metadata/[A-Za-z0-9_-]+\.json|sources\.csv|README\.md)$""")
