package cz.openkviff.tv.api

import org.json.JSONArray
import org.json.JSONObject

object Firestore {
    /** Firestore REST values to plain JSON: references become their document path. */
    fun decodeFields(fields: JSONObject?): JSONObject {
        val out = JSONObject()
        fields?.keys()?.forEach { k -> out.put(k, decode(fields.optJSONObject(k))) }
        return out
    }

    private fun decode(v: JSONObject?): Any? = when {
        v == null -> JSONObject.NULL
        v.has("mapValue") -> decodeFields(v.optJSONObject("mapValue")?.optJSONObject("fields"))
        v.has("arrayValue") -> JSONArray().apply {
            val values = v.optJSONObject("arrayValue")?.optJSONArray("values") ?: JSONArray()
            for (i in 0 until values.length()) put(decode(values.optJSONObject(i)))
        }
        v.has("integerValue") -> v.optString("integerValue").toLongOrNull() ?: 0L
        v.has("doubleValue") -> v.optDouble("doubleValue")
        v.has("booleanValue") -> v.optBoolean("booleanValue")
        v.has("stringValue") -> v.optString("stringValue")
        v.has("timestampValue") -> v.optString("timestampValue")
        v.has("referenceValue") -> v.optString("referenceValue")
        else -> JSONObject.NULL
    }

    fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
