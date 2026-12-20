package com.oddbitlab.hox.typing

import android.content.res.AssetManager
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.Reader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/** HXTM v3: sorted letter-code spellings, quantized unigram costs and CSR bigram rows.
 * All large tables stay in the read-only file mapping, including when mapped inside the APK. */
internal class TypingModel private constructor(private val data: ByteBuffer, val language: String,
                                              private val validWords: ByteBuffer?, list: Reader,
                                              val capitals: Capitals? = null, val spellings: Spellings? = null,
                                              val keep: KeepList? = null) : Lexicon {
    private fun u8(pos: Int) = data.get(pos).toInt() and 255
    private fun int(pos: Int) = data.getInt(pos)
    val words = int(8)
    val pairs = int(12)
    private val blobBytes = int(16)
    val alphabet = int(20)
    private val chars = CharArray(alphabet + 1)
    val bases = IntArray(alphabet + 1)
    private val codes = HashMap<Char, Int>()
    private val starts = 28 + 8 * alphabet
    private val uni = starts + 4 * (words + 1)
    private val rows = (uni + words + 3) and -4
    private val seconds = rows + 4 * (words + 1)
    private val bi = seconds + 4 * pairs
    private val blob = bi + pairs
    val apostrophe get() = code('\'')
    fun code(c: Char) = codes[c] ?: 0
    fun character(code: Int) = chars[code]
    init {
        require(int(0) == 0x4d545848 && int(4) == 3 && words in 1..250000 && pairs in 0..2000000 &&
            blobBytes > 0 && blob.toLong() + blobBytes == data.limit().toLong())
        val lang = (24..27).map { u8(it) }.filter { it != 0 }.map { it.toChar() }.joinToString("")
        require(lang == language && int(starts) == 0 && int(starts + 4 * words) == blobBytes &&
            int(rows) == 0 && int(rows + 4 * words) == pairs)
        for (i in 0 until alphabet) {
            val p = 28 + i * 8
            val code = u8(p + 4)
            require(code in 1..alphabet && u8(p + 5) in 1..alphabet && int(p) in 1..65535)
            chars[code] = int(p).toChar(); codes[chars[code]] = code; bases[code] = u8(p + 5)
        }
    }
    private fun start(word: Int) = int(starts + 4 * word)
    override val size get() = words
    override fun length(word: Int) = start(word + 1) - start(word)
    fun byte(word: Int, depth: Int): Int {
        val pos = start(word) + depth
        return if (pos < start(word + 1)) u8(blob + pos) else -1
    }
    fun text(word: Int): String = buildString {
        for (at in start(word) until start(word + 1)) append(chars[u8(blob + at)])
    }
    fun frequencyCost(word: Int) = u8(uni + word)
    /** -ln P(word), in nats. */
    fun unigramCost(word: Int) = frequencyCost(word) * 0.125
    /** -ln P(word | prev) from the stored pair, in nats, or -1 when the model has no such pair. */
    fun pairCost(prev: Int, word: Int): Double = pair(prev, word).let { if (it >= 0) u8(bi + it) * 0.125 else -1.0 }
    /** The word's letter codes into [out], at most its size; returns how many there are. Reads the mapping only. */
    fun codes(word: Int, out: IntArray): Int {
        val from = start(word); val n = minOf(start(word + 1) - from, out.size)
        for (i in 0 until n) out[i] = u8(blob + from + i)
        return n
    }
    fun languageCost(prev: Int, word: Int): Double {
        val backoff = 0.92 + frequencyCost(word) * 0.125
        val pair = pair(prev, word)
        return if (pair >= 0) minOf(backoff, u8(bi + pair) * 0.125) else backoff
    }
    // The stored pair's slot, or -1.
    private fun pair(prev: Int, word: Int): Int {
        if (prev < 0) return -1
        var a = int(rows + 4 * prev); val end = int(rows + 4 * (prev + 1)); var b = end
        while (a < b) {
            val m = (a + b) ushr 1
            if (int(seconds + 4 * m) < word) a = m + 1 else b = m
        }
        return if (a < end && int(seconds + 4 * a) == word) a else -1
    }
    /** -ln P(word | previous) with the unigram backoff, or null when the model lacks the word. */
    fun cost(word: String, previous: String?): Double? {
        val w = index(word)
        return if (w < 0) null else languageCost(previous?.let(::index) ?: -1, w)
    }
    fun hasPair(first: String, second: String): Boolean {
        val a = index(first); val b = index(second)
        return a >= 0 && b >= 0 && pair(a, b) >= 0
    }
    fun bound(lo: Int, hi: Int, depth: Int, target: Int): Int {
        var a = lo; var b = hi
        while (a < b) {
            val m = (a + b) ushr 1
            if (byte(m, depth) < target) a = m + 1 else b = m
        }
        return a
    }
    // Binary-search the mapped lexicon. Only the first three levels of boundaries are cached;
    // there is no in-memory copy of the word list.
    private val shallow = ConcurrentHashMap<Int, IntArray>()
    override fun child(lo: Int, hi: Int, depth: Int, c: Int): Long {
        val a: Int; val b: Int
        if (hi - lo == 1) return if (byte(lo, depth) == c) (lo.toLong() shl 32) or hi.toLong() else 0
        if (depth < 3 && hi - lo > 8) {
            val bounds = shallow.getOrPut(lo * 3 + depth) {
                val result = IntArray(alphabet + 2)
                var at = lo
                for (i in 1..alphabet + 1) { at = bound(at, hi, depth, i); result[i] = at }
                result
            }
            a = bounds[c]; b = bounds[c + 1]
        } else {
            a = bound(lo, hi, depth, c)
            if (a == hi || byte(a, depth) != c) return 0
            b = bound(a + 1, hi, depth, c + 1)
        }
        return if (a < b) (a.toLong() shl 32) or b.toLong() else 0
    }
    val neverSuggest = NeverSuggest(this, list)
    fun context(spelling: String) = neverSuggest.context(spelling, index(spelling))
    /** The three likeliest allowed words after `previous`; [fill] tops a short list up with the
     * commonest words. */
    fun nextWords(previous: Int, swears: Boolean, fill: Boolean = true): List<String> {
        if (previous < 0) return completions("", swears, previous).map { text(it) }
        val best = ArrayList<Int>(4)
        for (at in int(rows + 4 * previous) until int(rows + 4 * (previous + 1))) {
            if (neverSuggest.blocks(int(seconds + 4 * at), swears, previous)) continue
            val cost = u8(bi + at)
            val i = best.indexOfFirst { u8(bi + it) > cost }
            if (i >= 0) best.add(i, at) else if (best.size < 3) best.add(at)
            if (best.size > 3) best.removeAt(3)
        }
        val result = best.mapTo(ArrayList()) { text(int(seconds + 4 * it)) }
        if (fill && result.size < 3) for (i in completions("", swears, previous)) { val w = text(i); if (w !in result) result.add(w); if (result.size == 3) break }
        return result
    }
    /** The two likeliest words that complete a 1–3 letter `prefix` after `previous` (a word index, or
     * -1), by the word pairs with the unigram backoff, at most 8 letters longer (iOS
     * TypingDecoderModel.completions(of:after:), #2125). Walks only the prefix's range and the previous
     * word's pair row, which share their sort order. */
    fun completionsAfter(prefix: String, previous: Int, swears: Boolean): IntArray {
        if (prefix.length !in 1..3) return IntArray(0)
        val r = range(prefix)
        if (r == 0L) return IntArray(0)
        val lo = (r ushr 32).toInt(); val hi = r.toInt()
        var link = 0; var end = 0
        if (previous >= 0) {
            link = int(rows + 4 * previous); end = int(rows + 4 * (previous + 1))
            var upper = end
            while (link < upper) {
                val mid = (link + upper) ushr 1
                if (int(seconds + 4 * mid) < lo) link = mid + 1 else upper = mid
            }
        }
        val context = neverSuggest.restrictedContext(previous)
        val best = IntArray(2) { -1 }; val ranks = IntArray(2) { Int.MAX_VALUE }
        var next = if (link < end) int(seconds + 4 * link) else hi
        for (i in lo until hi) {
            val unigram = u8(uni + i)
            var cost = unigram + 7 // 0.92 nats of unigram backoff, in eighths of a nat.
            if (i == next) {
                cost = minOf(cost, u8(bi + link))
                link++
                next = if (link < end) int(seconds + 4 * link) else hi
            }
            val rank = cost * 256 + unigram
            if (length(i) <= prefix.length || length(i) > prefix.length + 8 || rank >= ranks[1]) continue
            if (neverSuggest.blocks(i, swears, context)) continue
            if (rank < ranks[0]) { best[1] = best[0]; ranks[1] = ranks[0]; best[0] = i; ranks[0] = rank }
            else { best[1] = i; ranks[1] = rank }
        }
        return best.filter { it >= 0 }.toIntArray()
    }
    // exp(-cost) for each stored unigram cost byte (cost = byte / 8 nats).
    private val frequency = DoubleArray(256) { kotlin.math.exp(-it / 8.0) }
    @Volatile private var wordStart: DoubleArray? = null
    @Volatile private var lastContinuation: Pair<String, DoubleArray?>? = null
    /** How much of the word list's frequency goes on from `prefix` with each letter, by letter code
     * (iOS TypingDecoderModel.continuations): null when no word starts with it, or every one ends
     * there. The word start's, the costliest (every word), and the last prefix's are kept. */
    fun continuations(prefix: String): DoubleArray? {
        if (prefix.isEmpty()) wordStart?.let { return it }
        lastContinuation?.let { if (it.first == prefix) return it.second }
        val r = range(prefix)
        val mass = if (r == 0L) null else {
            val depth = prefix.length
            val out = DoubleArray(alphabet + 1)
            var any = false
            for (i in (r ushr 32).toInt() until r.toInt()) {
                val code = byte(i, depth)
                if (code <= 0 || code == apostrophe) continue
                out[code] += frequency[u8(uni + i)]
                any = true
            }
            out.takeIf { any }
        }
        if (prefix.isEmpty()) wordStart = mass else lastContinuation = prefix to mass
        return mass
    }
    private fun range(prefix: String): Long {
        var a = 0; var b = words
        for (i in prefix.indices) {
            val c = code(prefix[i]); if (c == 0) return 0
            a = bound(a, b, i, c); b = bound(a, b, i, c + 1)
            if (a == b) return 0
        }
        return (a.toLong() shl 32) or b.toLong()
    }
    // Public, newline-delimited lowercase spellings outside the word-pair model, sorted by their UTF-8
    // bytes (`<lang>.valid`), each alone (English) or with a tab and its cost in eighths of a nat. Find a
    // literal in the mapped bytes without allocating a heap dictionary or calling an IME service.
    // -1 when it isn't listed, its cost, or [UNCOUNTED].
    private fun validEntry(word: String): Int {
        val data = validWords ?: return -1
        val bytes = word.encodeToByteArray()
        var lo = 0; var hi = data.limit()
        while (lo < hi) {
            var at = (lo + hi) ushr 1
            while (at > lo && data.get(at - 1) != 10.toByte()) at--
            var end = at
            while (data.get(end) != 10.toByte()) end++
            var key = at
            while (key < end && data.get(key) != 9.toByte()) key++
            var cmp = 0
            for (i in 0 until minOf(bytes.size, key - at)) {
                cmp = (data.get(at + i).toInt() and 0xff) - (bytes[i].toInt() and 0xff)
                if (cmp != 0) break
            }
            if (cmp == 0) cmp = (key - at) - bytes.size
            if (cmp == 0) {
                if (key == end) return UNCOUNTED
                var cost = 0
                for (i in key + 1 until end) cost = cost * 10 + (data.get(i) - 48)
                return cost
            }
            if (cmp < 0) lo = end + 1 else hi = at
        }
        return -1
    }
    fun validLiteral(word: String) = validEntry(word) >= 0
    /** What a listed spelling outside the model costs as a word, -ln P with the model's backoff, from
     * how often the books use it; null when it isn't listed or its list has no counts (English). */
    fun validCost(word: String): Double? = validEntry(word).takeIf { it in 0..255 }?.let { 0.92 + it * 0.125 }
    /** Whether a spelling outside the model is a real word: one the language's validity list has
     * (SCOWL for English, the books' attested spellings for the others), or a name the capitals
     * list has. */
    fun known(word: String) = validLiteral(word) || (capitals?.percent(word) ?: -1) >= 0
    /** Whether space never rewrites `word` (lowercase) into another word: a brand, name, tech term or
     * slang spelling the keep list has, typed exactly as intended. */
    fun kept(word: String) = keep?.kept(word) == true
    /** Whether `word` (lowercase) never takes a capital from the name-share list alone: an ordinary
     * word that shares its spelling with a name. Own spellings still apply. */
    fun neverCapital(word: String) = keep?.neverCapital(word) == true
    fun index(word: String): Int {
        val r = range(word); val a = (r ushr 32).toInt()
        return if (r != 0L && length(a) == word.length) a else -1
    }
    // Common prefixes get reused on consecutive words. No corpus-sized heap trie.
    private data class Prefix(val text: String, val swears: Boolean, val context: Int)
    private val prefixCache = object : LinkedHashMap<Prefix, IntArray>(96, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Prefix, IntArray>?) = size > 96
    }
    @Synchronized fun completions(prefix: String, swears: Boolean, previous: Int): IntArray {
        val key = Prefix(prefix, swears, neverSuggest.restrictedContext(previous))
        return prefixCache.getOrPut(key) { rankCompletions(key) }
    }
    private fun rankCompletions(key: Prefix): IntArray {
        val r = range(key.text)
        val best = IntArray(3) { -1 }
        for (word in (r ushr 32).toInt() until r.toInt()) {
            if (neverSuggest.blocks(word, key.swears, key.context)) continue
            val f = frequencyCost(word)
            for (i in best.indices) {
                if (best[i] == -1 || f < frequencyCost(best[i])) {
                    for (j in best.lastIndex downTo i+1) best[j] = best[j-1]
                    best[i] = word; break
                }
            }
        }
        val count = best.indexOf(-1)
        return if (count < 0) best else best.copyOf(count)
    }
    companion object {
        private const val UNCOUNTED = 256
        private const val EXTRACT_DIR = "typing"
        private const val STAMP_FILE = ".stamp"
        private val PACK_EXTENSIONS = listOf("hextm", "valid", "capitals", "spellings", "keep")
        private val LANG_DIR_PATTERN = Regex("[a-z]{2,3}")
        private val SHA256_RE = Regex("^[0-9a-f]{64}$")
        private data class AssetIndex(
            val names: Set<String>,
            val digests: Map<String, String>,
            val hasPack: ConcurrentHashMap<String, Boolean> = ConcurrentHashMap(),
        )
        private val assetIndexes = WeakHashMap<AssetManager, AssetIndex>()
        private val packLocks = ConcurrentHashMap<String, Any>()
        private val sharedAssets = ConcurrentHashMap<String, TypingModel>()
        private val failedExtractions = ConcurrentHashMap.newKeySet<String>()

        @Synchronized private fun assetIndex(assets: AssetManager): AssetIndex =
            assetIndexes.getOrPut(assets) {
                val names = assets.list("typing").orEmpty().toSet()
                val digests = if ("SHA256SUMS" in names) {
                    runCatching {
                        assets.open("typing/SHA256SUMS").bufferedReader().use { parseSha256Sums(it.readText()) }
                    }.getOrDefault(emptyMap())
                } else emptyMap()
                AssetIndex(names, digests)
            }

        /** Parses a SHA256SUMS manifest, accepting GNU binary-mode `*name` entries and ignoring malformed lines. */
        internal fun parseSha256Sums(text: String): Map<String, String> =
            text.lineSequence()
                .map { it.trim().split(Regex("\\s+"), limit = 2) }
                .filter { it.size == 2 }
                .mapNotNull { (rawHash, rawName) ->
                    val hash = rawHash.lowercase()
                    val name = rawName.trim().removePrefix("*")
                    if (SHA256_RE.matches(hash) && name.isNotEmpty()) name to hash else null
                }
                .toMap()

        internal fun parseSha256Sums(text: String, language: String): Map<String, String> =
            languageDigests(parseSha256Sums(text), language)

        private fun languageDigests(all: Map<String, String>, language: String): Map<String, String> =
            all.filterKeys { it.startsWith("$language.") }

        private fun packFileNames(names: Set<String>, language: String): List<String> =
            PACK_EXTENSIONS.mapNotNull { ext ->
                val base = "$language.$ext"
                if ("$base.hgz" in names || base in names) base else null
            }

        private fun packStamp(fileNames: Collection<String>, expectedDigests: Map<String, String>): String =
            fileNames.sorted().joinToString("\n") { name -> "$name:${expectedDigests[name] ?: "unstamped"}" }

        private fun isStampReady(packDir: File, fileNames: Collection<String>, expectedDigests: Map<String, String>): Boolean {
            val stampFile = File(packDir, STAMP_FILE)
            return stampFile.isFile &&
                runCatching { stampFile.readText() }.getOrNull() == packStamp(fileNames, expectedDigests) &&
                fileNames.all { File(packDir, it).let { f -> f.isFile && f.length() > 0 } }
        }

        /** True when [language] ships either raw (`<lang>.hextm`) or compressed (`<lang>.hextm.hgz`) in assets/typing. */
        fun hasPack(assets: AssetManager, language: String): Boolean {
            val index = assetIndex(assets)
            return index.hasPack.getOrPut(language) {
                "$language.hextm" in index.names || "$language.hextm.hgz" in index.names
            }
        }

        /** True after extracting [language] failed once in this process, so the keyboard stops retrying. */
        fun hasFailedExtraction(language: String): Boolean = language in failedExtractions

        internal fun resetExtractionFailuresForTest() {
            failedExtractions.clear()
        }

        /** True when [language] can load immediately without decompressing a `.hgz` pack on the calling thread. */
        fun isPackReady(assets: AssetManager, language: String, extractRoot: File): Boolean {
            val index = assetIndex(assets)
            if ("$language.hextm" in index.names) return true
            if (sharedAssets.containsKey(language)) return true
            if (language in failedExtractions) return false
            if ("$language.hextm.hgz" !in index.names) return false
            val fileNames = packFileNames(index.names, language)
            val expectedDigests = languageDigests(index.digests, language)
            return isStampReady(File(File(extractRoot, EXTRACT_DIR), language), fileNames, expectedDigests)
        }

        internal fun extractOrRememberFailure(language: String, extract: () -> File): File {
            val lock = packLocks.getOrPut(language) { Any() }
            synchronized(lock) {
                if (language in failedExtractions) throw IOException("Typing pack extraction previously failed: $language")
                return try {
                    extract()
                } catch (e: Exception) {
                    failedExtractions += language
                    throw e
                }
            }
        }

        /** Process-shared read-only asset model, so the keyboard and SpeechModel share one mapping of en.hextm.
         * Languages shipped compressed (`<lang>.hextm.hgz`) are unpacked once into [extractRoot]/typing/<lang>/. */
        fun sharedAsset(assets: AssetManager, language: String, extractRoot: File): TypingModel {
            val index = assetIndex(assets)
            val names = index.names
            val raw = "$language.hextm" in names
            val compressed = !raw && "$language.hextm.hgz" in names
            val name = if (raw || compressed) language else "en"
            sharedAssets[name]?.let { return it }
            val lock = packLocks.getOrPut(name) { Any() }
            synchronized(lock) {
                sharedAssets[name]?.let { return it }
                val model = if ("$name.hextm" in names) {
                    asset(assets, name)
                } else {
                    val file = extractOrRememberFailure(name) { extractPack(assets, index, name, extractRoot) }
                    assets.open("typing/never-suggest.tsv").bufferedReader().use { list ->
                        openFile(file, name, list)
                    }
                }
                sharedAssets[name] = model
                return model
            }
        }

        private fun extractPack(assets: AssetManager, index: AssetIndex, language: String, extractRoot: File): File {
            val names = index.names
            val sources = LinkedHashMap<String, () -> InputStream>()
            for (ext in PACK_EXTENSIONS) {
                val base = "$language.$ext"
                when {
                    "$base.hgz" in names -> sources[base] = { GZIPInputStream(assets.open("typing/$base.hgz")) }
                    base in names -> sources[base] = { assets.open("typing/$base") }
                }
            }
            if ("$language.hextm" !in sources) throw IOException("Missing typing pack: $language")
            val digests = languageDigests(index.digests, language)
            return unpackPack(File(File(extractRoot, EXTRACT_DIR), language), language, sources, digests)
        }

        internal fun unpackPack(packDir: File, language: String, sources: Map<String, () -> InputStream>,
                                expectedDigests: Map<String, String>): File {
            require("$language.hextm" in sources) { "Missing $language.hextm in pack" }
            val stamp = packStamp(sources.keys, expectedDigests)
            val stampFile = File(packDir, STAMP_FILE)
            if (isStampReady(packDir, sources.keys, expectedDigests)) return File(packDir, "$language.hextm")
            packDir.mkdirs()
            val tmpFiles = ArrayList<File>()
            try {
                for ((name, open) in sources) {
                    val temp = File(packDir, "$name.tmp")
                    tmpFiles += temp
                    val digest = expectedDigests[name]?.let { MessageDigest.getInstance("SHA-256") }
                    open().use { input ->
                        temp.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                digest?.update(buffer, 0, read)
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                    if (digest != null) {
                        val actual = digest.digest().joinToString("") { "%02x".format(it) }
                        if (actual != expectedDigests[name]) throw IOException("Typing pack checksum mismatch: $name")
                    }
                    val target = File(packDir, name)
                    if (target.exists()) target.delete()
                    if (!temp.renameTo(target)) throw IOException("Failed to install typing file: $name")
                    tmpFiles.remove(temp)
                }
                val stampTmp = File(packDir, "$STAMP_FILE.tmp")
                tmpFiles += stampTmp
                stampTmp.writeText(stamp)
                if (stampFile.exists()) stampFile.delete()
                if (!stampTmp.renameTo(stampFile)) throw IOException("Failed to write typing pack stamp: $language")
                tmpFiles.remove(stampTmp)
                val keepNames = sources.keys + STAMP_FILE
                packDir.listFiles().orEmpty().forEach { if (it.isFile && it.name !in keepNames) it.delete() }
            } catch (e: Exception) {
                tmpFiles.forEach { it.delete() }
                throw e
            }
            return File(packDir, "$language.hextm")
        }

        /** Removes unpacked typing packs under [extractRoot]/typing/ that are not in [keepLanguages]. */
        fun keepExtracted(extractRoot: File, keepLanguages: Set<String>) =
            keepExtracted(extractRoot) { keepLanguages }

        /** Removes unpacked typing packs under [extractRoot]/typing/, re-checking [keepLanguages] under the pack lock. */
        fun keepExtracted(extractRoot: File, keepLanguages: () -> Set<String>) {
            val root = File(extractRoot, EXTRACT_DIR)
            root.listFiles().orEmpty().forEach { entry ->
                if (entry.isDirectory && LANG_DIR_PATTERN.matches(entry.name) && entry.name !in keepLanguages()) {
                    val lock = packLocks.getOrPut(entry.name) { Any() }
                    synchronized(lock) {
                        if (entry.name !in keepLanguages()) {
                            entry.deleteRecursively()
                            sharedAssets.remove(entry.name)
                        }
                    }
                }
            }
        }

        private fun mapped(channel: FileChannel, offset: Long, size: Long): ByteBuffer {
            require(size in 1L..32_000_000L)
            return channel.map(FileChannel.MapMode.READ_ONLY, offset, size).order(ByteOrder.LITTLE_ENDIAN)
        }
        private fun open(model: ByteBuffer, language: String, valid: ByteBuffer?, list: Reader, capitals: ByteBuffer?,
                         spellings: ByteBuffer?, keep: ByteBuffer?): TypingModel {
            require(model.limit() >= 36 && model.getInt(20) in 1..250)
            for (sidecar in listOfNotNull(valid, capitals, spellings, keep)) require(sidecar.get(sidecar.limit() - 1) == 10.toByte())
            return TypingModel(model, language, valid, list, capitals?.let(::Capitals), spellings?.let(::Spellings),
                keep?.let(::KeepList))
        }
        private fun openFile(file: File, language: String, list: Reader): TypingModel {
            fun read(f: File) = FileInputStream(f).use { mapped(it.channel, 0, f.length()) }
            val valid = File(file.parentFile, language + ".valid").takeIf { it.isFile }?.let(::read)
            val capitals = File(file.parentFile, language + ".capitals").takeIf { it.isFile }?.let(::read)
            val spellings = File(file.parentFile, language + ".spellings").takeIf { it.isFile }?.let(::read)
            val keep = File(file.parentFile, language + ".keep").takeIf { it.isFile }?.let(::read)
            return open(read(file), language, valid, list, capitals, spellings, keep)
        }
        fun asset(assets: AssetManager, language: String): TypingModel {
            fun read(name: String) = assets.openFd("typing/" + name).use { fd ->
                FileInputStream(fd.fileDescriptor).use { mapped(it.channel, fd.startOffset, fd.declaredLength) }
            }
            val names = assetIndex(assets).names
            val capitals = if (language + ".capitals" in names) read(language + ".capitals") else null
            val valid = if (language + ".valid" in names) read(language + ".valid") else null
            val spellings = if (language + ".spellings" in names) read(language + ".spellings") else null
            val keep = if (language + ".keep" in names) read(language + ".keep") else null
            return assets.open("typing/never-suggest.tsv").bufferedReader().use { list ->
                open(read(language + ".hextm"), language, valid, list, capitals, spellings, keep)
            }
        }
        fun file(file: File, language: String): TypingModel {
            return File(file.parentFile, "never-suggest.tsv").bufferedReader().use { list ->
                openFile(file, language, list)
            }
        }
    }
}
