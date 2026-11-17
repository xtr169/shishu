package cn.shishu.core

import kotlinx.serialization.json.*
import java.io.Reader

/** Strict, depth/node bounded JSON reader. Visible strings are checkpointed before a broken body ends.
 * Paths are structural, so error text, tool arguments and hidden reasoning are never displayed.
 */
internal class StreamingJson(private val reader: Reader, private val protocol: Protocol, private val visible: (String) -> Unit) {
    private var look = reader.read()
    private var nodes = 0
    private fun step(): Int { val result = look; look = reader.read(); return result }
    private fun space() { while (look in listOf(32, 9, 10, 13)) step() }
    private fun expect(c: Char) { require(look == c.code) { "JSON格式不完整" }; step() }
    fun read(): JsonObject { val result = value(emptyList()); space(); require(look == -1); return result.jsonObject }
    private fun isVisible(path: List<String>): Boolean = when(protocol) {
        Protocol.CHAT -> path == listOf("choices", "0", "message", "content")
        Protocol.RESPONSES -> path.size == 5 && path[0] == "output" && path[2] == "content" && path[4] == "text"
    }
    private fun value(path: List<String>): JsonElement {
        require(path.size <= 48 && ++nodes <= 100_000) { "响应结构超过安全上限" }; space()
        return when(look) {
            '{'.code -> { step(); space(); val map = linkedMapOf<String, JsonElement>()
                if (look != '}'.code) while (true) {
                    space(); val key = string(false); require(!map.containsKey(key)) { "JSON字段重复" }
                    space(); expect(':'); map[key] = value(path + key); space()
                    if (look != ','.code) break; step()
                }; expect('}'); JsonObject(map)
            }
            '['.code -> { step(); space(); val list = mutableListOf<JsonElement>()
                if (look != ']'.code) while (true) { list += value(path + list.size.toString()); space(); if (look != ','.code) break; step() }
                expect(']'); JsonArray(list)
            }
            '"'.code -> JsonPrimitive(string(isVisible(path)))
            else -> { val token = StringBuilder()
                while (look != -1 && look.toChar() !in ",]} \t\r\n") { require(token.length < 128); token.append(step().toChar()) }
                when(val literal = token.toString()) {
                    "true" -> JsonPrimitive(true); "false" -> JsonPrimitive(false); "null" -> JsonNull
                    else -> { require(Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?").matches(literal)); codec.parseToJsonElement(literal) }
                }
            }
        }
    }
    private fun string(emit: Boolean): String {
        expect('"'); val result = StringBuilder(); val chunk = StringBuilder()
        fun append(c: Char) {
            result.append(c)
            if (emit) { chunk.append(c); if (chunk.length >= 4096 && !c.isHighSurrogate()) { visible(chunk.toString()); chunk.clear() } }
        }
        try {
            while (look != '"'.code) {
                require(look >= 32) { "JSON字符串中断" }
                val c = step().toChar()
                if (c != '\\') append(c) else {
                    val escaped = step().toChar()
                    append(when(escaped) {
                        '"', '\\', '/' -> escaped; 'b' -> '\b'; 'f' -> '\u000c'; 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'
                        'u' -> { val hex = StringBuilder(); repeat(4) { require(look != -1); hex.append(step().toChar()) }; hex.toString().toInt(16).toChar() }
                        else -> error("JSON转义非法")
                    })
                }
            }
            expect('"')
        } finally { if (emit && chunk.isNotEmpty()) visible(chunk.toString()) }
        return result.toString()
    }
}
