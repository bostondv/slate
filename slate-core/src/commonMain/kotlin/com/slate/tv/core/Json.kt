package com.slate.tv.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * The part of org.json that Slate uses, parsed by kotlinx.serialization. It writes text exactly as Android's
 * org.json does, because sync stores hashes of that text.
 */

class JSONException(message: String) : Exception(message)

private val lenient = Json { isLenient = true }

private fun parse(text: String): JsonElement = try {
    lenient.parseToJsonElement(text.trim().removePrefix("\uFEFF"))
} catch (e: IllegalArgumentException) {
    throw JSONException("Invalid JSON")
}

private fun wrap(element: JsonElement): Any = when (element) {
    is JsonNull -> JSONObject.NULL
    is JsonObject -> JSONObject().also { o -> element.forEach { (k, v) -> o.values[k] = wrap(v) } }
    is JsonArray -> JSONArray().also { a -> element.forEach { a.values.add(wrap(it)) } }
    is JsonPrimitive -> {
        val text = element.content
        if (element.isString) {
            text
        } else {
            text.toBooleanStrictOrNull() ?: text.toIntOrNull() ?: text.toLongOrNull() ?: text.toDoubleOrNull() ?: text
        }
    }
}

private fun asString(value: Any?): String? = if (value == null || value === JSONObject.NULL) null else value.toString()
private fun asBoolean(value: Any?): Boolean? = value as? Boolean ?: (value as? String)?.lowercase()?.toBooleanStrictOrNull()
private fun asDouble(value: Any?): Double? = (value as? Number)?.toDouble() ?: (value as? String)?.toDoubleOrNull()
private fun asLong(value: Any?): Long? = when (value) {
    is Int -> value.toLong()
    is Long -> value
    else -> asDouble(value)?.toLong()
}

private fun <T> required(value: T?, name: Any): T = value ?: throw JSONException("No usable value for $name")

class JSONObject() {
    internal val values = LinkedHashMap<String, Any>()

    constructor(text: String) : this() {
        val parsed = parse(text) as? JsonObject ?: throw JSONException("Not a JSON object")
        parsed.forEach { (k, v) -> values[k] = wrap(v) }
    }

    fun put(name: String, value: Any?): JSONObject = apply {
        if (value == null) values.remove(name) else values[name] = value
    }

    fun remove(name: String): Any? = values.remove(name)
    fun has(name: String) = name in values
    fun isNull(name: String) = values[name].let { it == null || it === NULL }
    fun keys(): Iterator<String> = values.keys.iterator()
    fun length() = values.size

    fun opt(name: String): Any? = values[name]
    fun optString(name: String, fallback: String = ""): String = asString(values[name]) ?: fallback
    fun optBoolean(name: String, fallback: Boolean = false): Boolean = asBoolean(values[name]) ?: fallback
    fun optInt(name: String, fallback: Int = 0): Int = asLong(values[name])?.toInt() ?: fallback
    fun optLong(name: String, fallback: Long = 0L): Long = asLong(values[name]) ?: fallback
    fun optDouble(name: String, fallback: Double = Double.NaN): Double = asDouble(values[name]) ?: fallback
    fun optJSONObject(name: String): JSONObject? = values[name] as? JSONObject
    fun optJSONArray(name: String): JSONArray? = values[name] as? JSONArray

    fun get(name: String): Any = required(values[name], name)
    fun getString(name: String): String = required(asString(values[name]), name)
    fun getBoolean(name: String): Boolean = required(asBoolean(values[name]), name)
    fun getInt(name: String): Int = required(asLong(values[name]), name).toInt()
    fun getLong(name: String): Long = required(asLong(values[name]), name)
    fun getDouble(name: String): Double = required(asDouble(values[name]), name)
    fun getJSONObject(name: String): JSONObject = required(optJSONObject(name), name)
    fun getJSONArray(name: String): JSONArray = required(optJSONArray(name), name)

    override fun toString(): String = StringBuilder().also { write(it, this) }.toString()

    companion object {
        @OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)
        @kotlin.native.HiddenFromObjC
        val NULL: Any = object {
            override fun toString() = "null"
        }
    }
}

class JSONArray() {
    internal val values = ArrayList<Any>()

    constructor(text: String) : this() {
        val parsed = parse(text) as? JsonArray ?: throw JSONException("Not a JSON array")
        parsed.forEach { values.add(wrap(it)) }
    }

    constructor(items: Collection<*>) : this() {
        items.forEach { put(it) }
    }

    fun put(value: Any?): JSONArray = apply { values.add(value ?: JSONObject.NULL) }
    fun length() = values.size

    fun opt(index: Int): Any? = values.getOrNull(index)
    fun optString(index: Int, fallback: String = ""): String = asString(opt(index)) ?: fallback
    fun optInt(index: Int, fallback: Int = 0): Int = asLong(opt(index))?.toInt() ?: fallback
    fun optLong(index: Int, fallback: Long = 0L): Long = asLong(opt(index)) ?: fallback
    fun optJSONObject(index: Int): JSONObject? = opt(index) as? JSONObject
    fun optJSONArray(index: Int): JSONArray? = opt(index) as? JSONArray

    fun get(index: Int): Any = required(opt(index), index)
    fun getString(index: Int): String = required(asString(opt(index)), index)
    fun getInt(index: Int): Int = required(asLong(opt(index)), index).toInt()
    fun getLong(index: Int): Long = required(asLong(opt(index)), index)
    fun getJSONObject(index: Int): JSONObject = required(optJSONObject(index), index)
    fun getJSONArray(index: Int): JSONArray = required(optJSONArray(index), index)

    override fun toString(): String = StringBuilder().also { write(it, this) }.toString()
}

private fun write(out: StringBuilder, value: Any?) {
    when (value) {
        null -> out.append("null")
        is JSONObject -> {
            out.append('{')
            value.values.entries.forEachIndexed { i, (k, v) ->
                if (i > 0) out.append(',')
                quote(out, k)
                out.append(':')
                write(out, v)
            }
            out.append('}')
        }
        is JSONArray -> {
            out.append('[')
            value.values.forEachIndexed { i, v ->
                if (i > 0) out.append(',')
                write(out, v)
            }
            out.append(']')
        }
        is Number -> {
            val whole = value.toLong()
            if ((value is Double || value is Float) && value.toDouble() == whole.toDouble()) out.append(whole) else out.append(value)
        }
        is Boolean -> out.append(value)
        JSONObject.NULL -> out.append("null")
        else -> quote(out, value.toString())
    }
}

private fun quote(out: StringBuilder, text: String) {
    out.append('"')
    for (c in text) {
        when (c) {
            '"', '\\', '/' -> out.append('\\').append(c)
            '\t' -> out.append("\\t")
            '\b' -> out.append("\\b")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\u000C' -> out.append("\\f")
            else -> if (c.code <= 0x1F) out.append("\\u").append(c.code.toString(16).padStart(4, '0')) else out.append(c)
        }
    }
    out.append('"')
}
