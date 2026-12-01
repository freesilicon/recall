package org.freesilicon.recall.engine

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Zero-dependency CLIP byte-level BPE tokenizer reading Hugging Face `tokenizer.json`
 * (`mobileclip_s0_tokenizer.json`). Produces fixed-length 77-token `LongArray` sequences:
 * `[BOS (49406), ...tokens..., EOS (49407), PAD (0)...]`.
 */
class ClipBpeTokenizer internal constructor(
    private val vocab: Map<String, Int>,
    private val bpeRanks: Map<Pair<String, String>, Int>,
    private val bosId: Int = DEFAULT_BOS_ID,
    private val eosId: Int = DEFAULT_EOS_ID,
    private val padId: Int = DEFAULT_PAD_ID,
) {
    private val byteEncoder: Map<Int, Char> = buildByteToUnicode()
    private val cache = HashMap<String, List<String>>()

    fun encode(text: String, maxLength: Int = CONTEXT_LENGTH): LongArray {
        val out = LongArray(maxLength) { padId.toLong() }
        if (maxLength <= 0) return out
        out[0] = bosId.toLong()
        var pos = 1
        val limit = (maxLength - 1).coerceAtLeast(1)

        val cleaned = WHITESPACE_REGEX.replace(text.trim(), " ").lowercase(Locale.ROOT)
        if (cleaned.isNotEmpty()) {
            for (match in SPLIT_REGEX.findAll(cleaned)) {
                if (pos >= limit) break
                val tokenBytes = match.value.toByteArray(Charsets.UTF_8)
                val encoded = StringBuilder(tokenBytes.size)
                for (b in tokenBytes) {
                    encoded.append(byteEncoder[b.toInt() and 0xFF] ?: ' ')
                }
                for (bpePiece in bpe(encoded.toString())) {
                    if (pos >= limit) break
                    val id = vocab[bpePiece] ?: continue
                    out[pos++] = id.toLong()
                }
            }
        }
        out[pos.coerceAtMost(maxLength - 1)] = eosId.toLong()
        return out
    }

    private fun bpe(token: String): List<String> {
        cache[token]?.let { return it }
        if (token.isEmpty()) return emptyList()

        val word = ArrayList<String>(token.length)
        for (i in 0 until token.length - 1) {
            word.add(token[i].toString())
        }
        word.add("${token.last()}</w>")

        while (word.size > 1) {
            var bestPair: Pair<String, String>? = null
            var bestRank = Int.MAX_VALUE
            for (i in 0 until word.size - 1) {
                val pair = word[i] to word[i + 1]
                val rank = bpeRanks[pair]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestPair = pair
                }
            }
            if (bestPair == null) break

            val first = bestPair.first
            val second = bestPair.second
            val merged = ArrayList<String>(word.size)
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == first && word[i + 1] == second) {
                    merged.add(first + second)
                    i += 2
                } else {
                    merged.add(word[i])
                    i += 1
                }
            }
            word.clear()
            word.addAll(merged)
        }

        val result = word.toList()
        if (cache.size < MAX_CACHE_ENTRIES) {
            cache[token] = result
        }
        return result
    }

    companion object {
        const val TOKENIZER_ASSET = "recall_models/mobileclip_s0_tokenizer.json"
        const val CONTEXT_LENGTH = 77
        const val DEFAULT_BOS_ID = 49406
        const val DEFAULT_EOS_ID = 49407
        const val DEFAULT_PAD_ID = 0
        private const val MAX_CACHE_ENTRIES = 4096

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SPLIT_REGEX = Regex(
            "'s|'t|'re|'ve|'m|'ll|'d|[\\p{L}]+|[\\p{N}]|[^\\s\\p{L}\\p{N}]+",
            RegexOption.IGNORE_CASE,
        )

        fun load(context: Context): ClipBpeTokenizer? {
            val raw = readAssetOrResource(context, TOKENIZER_ASSET) ?: return null
            return parse(raw.decodeToString())
        }

        internal fun parse(jsonText: String): ClipBpeTokenizer? = try {
            val root = JSONObject(jsonText)
            val model = root.getJSONObject("model")
            val vocabObj = model.getJSONObject("vocab")
            val vocab = HashMap<String, Int>(vocabObj.length())
            val keys = vocabObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                vocab[k] = vocabObj.getInt(k)
            }

            val mergesArr = model.getJSONArray("merges")
            val ranks = HashMap<Pair<String, String>, Int>(mergesArr.length())
            for (i in 0 until mergesArr.length()) {
                val entry = mergesArr.getString(i)
                val sp = entry.indexOf(' ')
                if (sp > 0 && sp < entry.length - 1) {
                    ranks[entry.substring(0, sp) to entry.substring(sp + 1)] = i
                }
            }

            val bos = vocab["<|startoftext|>"] ?: DEFAULT_BOS_ID
            val eos = vocab["<|endoftext|>"] ?: DEFAULT_EOS_ID
            val pad = vocab["!"] ?: DEFAULT_PAD_ID
            ClipBpeTokenizer(vocab, ranks, bos, eos, pad)
        } catch (_: Throwable) {
            null
        }

        internal fun readAssetOrResource(context: Context, assetPath: String): ByteArray? {
            return try {
                context.assets.open(assetPath).use { it.readBytes() }
            } catch (_: Throwable) {
                try {
                    ClipBpeTokenizer::class.java.classLoader
                        ?.getResourceAsStream(assetPath)
                        ?.use { it.readBytes() }
                } catch (_: Throwable) {
                    null
                }
            }
        }

        /** Standard GPT-2 / CLIP byte-to-unicode reversible mapping. */
        private fun buildByteToUnicode(): Map<Int, Char> {
            val bs = ArrayList<Int>(256)
            for (b in 33..126) bs.add(b)
            for (b in 161..172) bs.add(b)
            for (b in 174..255) bs.add(b)
            val cs = ArrayList<Int>(bs)
            var n = 0
            for (b in 0..255) {
                if (b !in bs) {
                    bs.add(b)
                    cs.add(256 + n)
                    n++
                }
            }
            val map = HashMap<Int, Char>(256)
            for (i in bs.indices) {
                map[bs[i]] = cs[i].toChar()
            }
            return map
        }
    }
}
