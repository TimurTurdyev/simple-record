package dev.timurt.simplerecord.transcription.model

import dev.timurt.simplerecord.core.text.hex
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.timurt.simplerecord.core.logging.Logger
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.io.InputStream
import java.security.MessageDigest

/**
 * A GigaAM v3 RNNT build from sherpa-onnx: [PUNCT] writes punctuation, capitals and digits, [PLAIN] hears more
 * words but writes bare lower case; the transcript takes words from the second and the rest from the first.
 * Downloaded or imported only when the user asks. Every file is checked by SHA-256: onnxruntime aborts
 * the whole process on a broken model.
 */
class SpeechModel(context: Context, private val spec: Spec = PUNCT) {
    /** One model build: where it lives, where it comes from, what its files must be. */
    class Spec(val name: String, val archiveName: String, val archiveSize: Long, val urls: List<String>, val parts: List<Part>)

    private val resolver = context.contentResolver
    private val root = File(context.filesDir, "asr")
    val dir = File(root, spec.name)

    /** One file of the model; [twins] are other builds of it, as size to SHA-256, with the same graph and weights. */
    data class Part(val name: String, val size: Long, val sha256: String, val twins: Map<Long, String> = emptyMap()) {
        fun fits(size: Long): Boolean = size == this.size || size in twins
        fun fits(size: Long, hash: String): Boolean = (size == this.size && hash == sha256) || twins[size] == hash
    }

    val encoder get() = File(dir, "encoder.int8.onnx")
    val decoder get() = File(dir, "decoder.onnx")
    val joiner get() = File(dir, "joiner.onnx")
    val tokens get() = File(dir, "tokens.txt")

    /** A model of one file, as [VOICE]: the file itself. */
    val single get() = File(dir, spec.parts.first().name)

    /** Cheap check: files in place with the expected sizes; hashes were checked on import. */
    fun isInstalled(): Boolean = spec.parts.all { it.fits(File(dir, it.name).length()) }

    fun sizeBytes(): Long = spec.parts.sumOf { it.size }

    sealed interface ImportResult {
        data object Done : ImportResult
        /** None of the picked files belong to the model. */
        data object NotModel : ImportResult
        data class Missing(val names: List<String>) : ImportResult
        data class Corrupt(val names: List<String>) : ImportResult
        data class Failed(val error: Throwable) : ImportResult
        data object Cancelled : ImportResult
    }

    private class Source(val name: String, val open: () -> InputStream?)

    /** Takes the release archive (`.tar.bz2`) or the model files themselves. [onProgress] gets bytes read. */
    fun import(uris: List<Uri>, onProgress: (Long) -> Unit): ImportResult =
        install(uris.map { uri -> Source(displayName(uri) ?: uri.lastPathSegment.orEmpty()) { resolver.openInputStream(uri) } }, onProgress) { false }

    /**
     * Downloads the release archive and installs it the same way as an imported one.
     * The only request the app makes to the internet, and only when the user asks.
     * A source that fails to connect, breaks off or gives wrong files gives way to the next one.
     */
    fun download(onProgress: (read: Long, total: Long) -> Unit, isCancelled: () -> Boolean): ImportResult {
        // The upstream's failure says more than the mirror's, which may be closed.
        var first: ImportResult? = null
        for (url in spec.urls) {
            if (isCancelled()) return ImportResult.Cancelled
            val from = sourceName(url)
            var total = spec.archiveSize
            val source = Source(spec.archiveName) {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    connection.disconnect()
                    throw IOException("HTTP ${connection.responseCode}")
                }
                connection.contentLengthLong.takeIf { it > 0 }?.let { total = it }
                log.i { "downloading from $from" }
                connection.inputStream
            }
            val result = install(listOf(source), { onProgress(it, total) }, isCancelled)
            if (result == ImportResult.Done || result == ImportResult.Cancelled) return result
            log.w { "source $from gave no model: $result" }
            if (first == null) first = result
        }
        return first ?: ImportResult.Failed(IOException("no source"))
    }

    private fun install(sources: List<Source>, onProgress: (Long) -> Unit, isCancelled: () -> Boolean): ImportResult {
        val tmp = File(root, "${spec.name}.import")
        tmp.deleteRecursively()
        tmp.mkdirs()
        return try {
            val hashes = HashMap<String, String>()
            var read = 0L
            val count = { n: Long ->
                if (isCancelled()) throw CancelledImport()
                read += n
                onProgress(read)
            }
            for (source in sources) {
                val name = source.name
                log.i { "installing from $name" }
                source.open()?.use { input ->
                    if (name.endsWith(".tar.bz2") || name.endsWith(".tbz2")) {
                        val tar = TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(Counting(input, count), BUFFER)))
                        while (true) {
                            val entry = tar.nextEntry ?: break
                            val base = entry.name.substringAfterLast('/')
                            if (entry.isDirectory || spec.parts.none { it.name == base }) continue
                            hashes[base] = copy(tar, File(tmp, base))
                        }
                    } else if (spec.parts.any { it.name == name }) {
                        hashes[name] = copy(Counting(input, count), File(tmp, name))
                    }
                }
            }
            if (hashes.isEmpty()) return ImportResult.NotModel
            val missing = spec.parts.filter { it.name !in hashes }.map { it.name }
            if (missing.isNotEmpty()) return ImportResult.Missing(missing)
            val corrupt = spec.parts.filter { !it.fits(File(tmp, it.name).length(), hashes.getValue(it.name)) }.map { it.name }
            if (corrupt.isNotEmpty()) return ImportResult.Corrupt(corrupt)
            dir.deleteRecursively()
            check(tmp.renameTo(dir)) { "cannot move model into place" }
            log.i { "model installed, ${read / 1024 / 1024} MB read" }
            ImportResult.Done
        } catch (e: CancelledImport) {
            log.i { "model install cancelled" }
            ImportResult.Cancelled
        } catch (e: Exception) {
            log.w(e) { "model import failed" }
            ImportResult.Failed(e)
        } finally {
            tmp.deleteRecursively()
        }
    }

    fun delete() {
        dir.deleteRecursively()
        log.i { "model ${spec.name} deleted" }
    }

    private fun copy(input: InputStream, target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        target.outputStream().use { out ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                out.write(buffer, 0, n)
            }
        }
        return digest.hex()
    }

    private fun sourceName(url: String): String =
        if (url.startsWith(MIRROR)) "timcode.ru" else url.substringAfter("github.com/").substringBefore("/releases")

    private fun displayName(uri: Uri): String? =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private class CancelledImport : Exception()

    private class Counting(private val inner: InputStream, private val onRead: (Long) -> Unit) : InputStream() {
        override fun read(): Int = inner.read().also { if (it >= 0) onRead(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) onRead(it.toLong()) }
        override fun close() = inner.close()
    }

    companion object {
        // The upstream release first, the author's copy of the same files when GitHub is out of reach.
        private const val MIRROR = "https://timcode.ru/dl/simple-record/models"
        private const val PUNCT_ARCHIVE = "sherpa-onnx-nemo-transducer-punct-giga-am-v3-russian-2025-12-16.tar.bz2"
        private const val PLAIN_ARCHIVE = "sherpa-onnx-nemo-transducer-giga-am-v3-russian-2025-12-16.tar.bz2"

        val PUNCT = Spec(
            name = "gigaam-v3-rnnt-punct",
            archiveName = PUNCT_ARCHIVE,
            archiveSize = 170_197_019L,
            urls = listOf(
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$PUNCT_ARCHIVE",
                "$MIRROR/$PUNCT_ARCHIVE",
            ),
            parts = listOf(
                Part("encoder.int8.onnx", 224_570_820, "369f35a71bf288d3b8e0391fabd8dba5f2314088d440bca474056b7b4b6e66bf"),
                Part("decoder.onnx", 4_600_132, "38fc7475443ea2a26f63211ca350f73ac50fff824ab7a3876ee2bd610c53bbc4"),
                Part("joiner.onnx", 2_712_896, "602ff7017a93311aad34df1437c8d7f49911353c13d6eae7a6ee7b041339465c"),
                Part("tokens.txt", 13_354, "39abae20e692998290c574e606f11a9edef2902a1995463fcff63d1490cf22b7"),
            ),
        )

        // On 63 places settled by ear it got 28 right where the punctuated build got 21.
        val PLAIN = Spec(
            name = "gigaam-v3-rnnt",
            archiveName = PLAIN_ARCHIVE,
            archiveSize = 167_388_020L,
            urls = listOf(
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$PLAIN_ARCHIVE",
                "$MIRROR/$PLAIN_ARCHIVE",
            ),
            parts = listOf(
                Part("encoder.int8.onnx", 224_570_814, "0ec54e5f130a91c0f228d21795ede10b31c992a1f73e45dcd827e843a71a9b50"),
                Part("decoder.onnx", 3_331_651, "5d1cfef155d8e07f213bd2f3229b5f6c5c29355c7fa5c1b9eb62cb1925725254"),
                Part("joiner.onnx", 1_440_448, "fd1d02f45c2ad3d6b67cc149811ad794ab4b020ed49a0a9e2790a8619d1cddd8"),
                Part("tokens.txt", 196, "17cc514451bcceac9c280068c71502f8448f99e9fb1456b8d0761651fd0392f2"),
            ),
        )

        private const val VOICE_FILE = "3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx"

        // Voice prints: 3D-Speaker ERes2Net base, Apache-2.0. On the phone's split calls it told people apart
        // with about 5% equal error rate on 8 s of speech, against 22% for WeSpeaker ResNet34.
        val VOICE = Spec(
            name = "voiceprint-eres2net",
            archiveName = VOICE_FILE,
            archiveSize = 39_593_761L,
            urls = listOf(
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/$VOICE_FILE",
                "$MIRROR/$VOICE_FILE",
            ),
            // The two builds differ only in the exporter version written into the file.
            parts = listOf(
                Part(
                    VOICE_FILE, 39_593_761, "1a331345f04805badbb495c775a6ddffcdd1a732567d5ec8b3d5749e3c7a5e4b",
                    twins = mapOf(39_593_762L to "f1ee61be04000b50392a63442e5dd9feaea7e81dddd494d3647cf1c3d88a1498"),
                ),
            ),
        )

        private const val TIMEOUT_MS = 30_000
        private const val BUFFER = 256 * 1024
        private val log = Logger("SpeechModel")
    }
}
