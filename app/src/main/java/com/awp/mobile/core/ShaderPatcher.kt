package com.awp.mobile.core

/**
 * 1:1 Kotlin port of core/shader_patcher.py for Android GLSL ES compatibility.
 */
object ShaderPatcher {
    private val SAMPLE_IDENT_RE = Regex("""\bsample\b""")
    private val CONST_INT_SAMPLECOUNT_RE = Regex("""\b(const\s+)int(\s+sampleCount\s*=\s*)(\d+)(\s*;)""")
    private val FOR_INT_LOOP_RE = Regex(
        """\bfor\s*\(\s*int(\s+[A-Za-z_]\w*\s*=\s*)(\d+)(\s*;\s*[A-Za-z_]\w*\s*[<>]=?\s*sampleCount\b)"""
    )
    private val FLOAT_DECL_INT_RE = Regex("""(\b(?:const\s+)?float\s+[A-Za-z_]\w*\s*=\s*)(-?\d+)(\s*[;,)])""")
    private val VEC_COMP_ASSIGN_INT_RE = Regex("""(\.[xyzwrgba]\s*=\s*)(-?\d+)(\s*;)""")
    private val SAMPLEDROP_MINUS_ONE_RE = Regex("""(\bsampleCount\s*-\s*)(\d+)(?!\.\d|\d)""")
    private val INT_MUL_TWO_MINUS_ONE_RE = Regex("""(\*\s*)(\d+)(\s*-\s*)(\d+)(?!\.\d|\d)""")
    private val FLOAT_ARITH_LEFT_INT_RE = Regex("""(?<![\w.])(\d+)(\s*[*/+-]\s*\d+\.\d+)""")
    private val FLOAT_ARITH_RIGHT_INT_RE = Regex("""(\d+\.\d+\s*[*/+-]\s*)(\d+)(?![\w.])""")
    private val VEC_OR_CAST_CALL_RE = Regex("""\b(vec[234]|CAST[234])\s*\(([^()]*)\)""")
    private val BARE_INT_RE = Regex("""(?<![\w.])(-?\d+)(?![\w.])""")
    private val INT_TIMES_FUNC_RE = Regex(
        """(?<![\w.])(\d+)(\s*\*\s*(?:abs|sin|cos|tan|sqrt|min|max|mix|clamp|step|smoothstep|length|dot|pow|exp|log|fract|frac)\s*\()"""
    )

    private fun splitCodeAndComments(source: String): List<Pair<Boolean, String>> {
        val chunks = ArrayList<Pair<Boolean, String>>()
        var i = 0
        val n = source.length
        var bufStart = 0

        while (i < n) {
            val ch = source[i]
            if (ch == '/' && i + 1 < n && source[i + 1] == '/') {
                if (i > bufStart) chunks.add(true to source.substring(bufStart, i))
                val end = source.indexOf('\n', i)
                if (end == -1) {
                    chunks.add(false to source.substring(i))
                    return chunks
                }
                chunks.add(false to source.substring(i, end))
                i = end
                bufStart = i
                continue
            }
            if (ch == '/' && i + 1 < n && source[i + 1] == '*') {
                if (i > bufStart) chunks.add(true to source.substring(bufStart, i))
                val found = source.indexOf("*/", i + 2)
                if (found == -1) {
                    chunks.add(false to source.substring(i))
                    return chunks
                }
                val end = found + 2
                chunks.add(false to source.substring(i, end))
                i = end
                bufStart = i
                continue
            }
            if (ch == '#') {
                val lineStart = source.lastIndexOf('\n', (i - 1).coerceAtLeast(0)).let { idx ->
                    if (i == 0) 0 else if (idx == -1) 0 else idx + 1
                }
                val prefix = source.substring(lineStart, i)
                if (prefix.all { it == ' ' || it == '\t' }) {
                    if (i > bufStart) chunks.add(true to source.substring(bufStart, i))
                    var end = i
                    while (end < n) {
                        val nl = source.indexOf('\n', end)
                        if (nl == -1) {
                            end = n
                            break
                        }
                        if (nl > 0 && source[nl - 1] == '\\') {
                            end = nl + 1
                            continue
                        }
                        end = nl
                        break
                    }
                    chunks.add(false to source.substring(i, end))
                    i = end
                    bufStart = i
                    continue
                }
            }
            i++
        }
        if (bufStart < n) chunks.add(true to source.substring(bufStart))
        return chunks
    }

    private fun patchCodeSegment(input: String): String {
        var code = input
        code = SAMPLE_IDENT_RE.replace(code, "_sample")
        code = CONST_INT_SAMPLECOUNT_RE.replace(code, "$1float$2$3.0$4")
        code = FOR_INT_LOOP_RE.replace(code, "for (float$1$2.0$3")
        code = FLOAT_DECL_INT_RE.replace(code, "$1$2.0$3")
        code = VEC_COMP_ASSIGN_INT_RE.replace(code, "$1$2.0$3")
        code = SAMPLEDROP_MINUS_ONE_RE.replace(code, "$1$2.0")
        code = INT_MUL_TWO_MINUS_ONE_RE.replace(code, "$1$2.0$3$4.0")
        code = FLOAT_ARITH_LEFT_INT_RE.replace(code, "$1.0$2")
        code = FLOAT_ARITH_RIGHT_INT_RE.replace(code, "$1$2.0")
        code = INT_TIMES_FUNC_RE.replace(code, "$1.0$2")
        code = VEC_OR_CAST_CALL_RE.replace(code) { m ->
            val fn = m.groupValues[1]
            val args = m.groupValues[2]
            if ('[' in args || ']' in args) {
                m.value
            } else {
                val patchedArgs = BARE_INT_RE.replace(args) { bm -> "${bm.groupValues[1]}.0" }
                "$fn($patchedArgs)"
            }
        }
        return code
    }

    fun patchShader(source: String): String {
        val sb = StringBuilder(source.length + 64)
        for ((isCode, text) in splitCodeAndComments(source)) {
            sb.append(if (isCode) patchCodeSegment(text) else text)
        }
        return sb.toString()
    }
}
