package com.getgua.virtscreen

/**
 * JSON minimal, murni Kotlin tanpa dependensi — dipakai lapisan HTTP
 * Automation API supaya bisa diuji di JVM tanpa Android (org.json tidak
 * ada di JDK standar; menambah library JSON hanya untuk API ini
 * berlebihan).
 *
 * Hanya yang dibutuhkan API: membangun objek respons dan membaca body
 * request yang berupa objek JSON datar (string/angka/boolean/null,
 * plus objek/array bersarang sebagai potongan mentah).
 */
object MiniJson {

    /** Nilai JSON mentah (sudah berupa JSON valid) — disisipkan tanpa kutip. */
    class Raw(val json: String)

    /** Escape satu string menjadi isi string JSON (tanpa kutip luar). */
    fun escape(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }

    fun quote(s: String): String = "\"" + escape(s) + "\""

    /** Bangun objek JSON dari pasangan kunci-nilai (String/Boolean/Number/Raw/null). */
    fun obj(vararg pairs: Pair<String, Any?>): String {
        val sb = StringBuilder()
        sb.append('{')
        pairs.forEachIndexed { i, (k, v) ->
            if (i > 0) sb.append(',')
            sb.append(quote(k)).append(':')
            sb.append(value(v))
        }
        sb.append('}')
        return sb.toString()
    }

    fun value(v: Any?): String = when (v) {
        null -> "null"
        is Raw -> v.json
        is String -> quote(v)
        is Boolean, is Number -> v.toString()
        else -> quote(v.toString())
    }

    /** Objek sukses standar: {"ok":true, ...tambahan}. */
    fun ok(vararg pairs: Pair<String, Any?>): String {
        val all = arrayOf<Pair<String, Any?>>("ok" to true, *pairs)
        return obj(*all)
    }

    /** Objek error standar: {"ok":false,"error":"pesan"}. */
    fun err(message: String): String =
        obj("ok" to false, "error" to message)

    /**
     * Parse objek JSON datar menjadi peta kunci -> nilai string.
     * Nilai string di-decode (escape JSON diurai); angka/boolean/null
     * dikembalikan sebagai token mentahnya; objek/array bersarang
     * dikembalikan sebagai potongan JSON mentahnya.
     * @throws IllegalArgumentException bila bukan objek JSON valid.
     */
    fun parseObject(json: String): Map<String, String> {
        return Parser(json).parseObjectTop()
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun parseObjectTop(): Map<String, String> {
            skipWs()
            if (i >= s.length || s[i] != '{') {
                throw IllegalArgumentException("bukan objek JSON")
            }
            i++
            val out = LinkedHashMap<String, String>()
            skipWs()
            if (i < s.length && s[i] == '}') {
                i++
                return out
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                if (i >= s.length || s[i] != ':') {
                    throw IllegalArgumentException("':' tidak ada setelah kunci")
                }
                i++
                skipWs()
                out[key] = parseValue()
                skipWs()
                when {
                    i < s.length && s[i] == ',' -> {
                        i++
                        continue
                    }
                    i < s.length && s[i] == '}' -> {
                        i++
                        break
                    }
                    else -> throw IllegalArgumentException("',' atau '}' tidak ada")
                }
            }
            return out
        }

        private fun parseValue(): String {
            if (i >= s.length) throw IllegalArgumentException("nilai kosong")
            return when (s[i]) {
                '"' -> parseString()
                '{', '[' -> parseBalanced()
                else -> parseToken()
            }
        }

        private fun parseBalanced(): String {
            val open = s[i]
            val close = if (open == '{') '}' else ']'
            var depth = 0
            var inStr = false
            var esc = false
            val start = i
            while (i < s.length) {
                val c = s[i]
                if (inStr) {
                    if (esc) esc = false
                    else if (c == '\\') esc = true
                    else if (c == '"') inStr = false
                } else {
                    if (c == '"') inStr = true
                    else if (c == open) depth++
                    else if (c == close) {
                        depth--
                        if (depth == 0) {
                            i++
                            return s.substring(start, i)
                        }
                    }
                }
                i++
            }
            throw IllegalArgumentException("objek/array tidak tertutup")
        }

        private fun parseToken(): String {
            val start = i
            while (i < s.length && s[i] != ',' && s[i] != '}' && !s[i].isWhitespace()) i++
            if (i == start) throw IllegalArgumentException("token kosong")
            return s.substring(start, i)
        }

        private fun parseString(): String {
            if (i >= s.length || s[i] != '"') {
                throw IllegalArgumentException("string harus dibuka '\"'")
            }
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i]
                if (c == '"') {
                    i++
                    return sb.toString()
                }
                if (c == '\\') {
                    i++
                    if (i >= s.length) break
                    when (s[i]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 >= s.length) {
                                throw IllegalArgumentException("escape \\u tidak lengkap")
                            }
                            val hex = s.substring(i + 1, i + 5)
                            val code = hex.toIntOrNull(16)
                                ?: throw IllegalArgumentException("escape \\u tidak valid")
                            sb.append(code.toChar())
                            i += 4
                        }
                        else -> throw IllegalArgumentException("escape tidak dikenal")
                    }
                    i++
                } else {
                    sb.append(c)
                    i++
                }
            }
            throw IllegalArgumentException("string tidak tertutup")
        }

        private fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }
    }
}
