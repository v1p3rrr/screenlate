package com.vpr.screenlate.dictionary.api.imports

import java.io.InputStream

/** Identifies the header of a Yomitan export without consuming the profile or dictionary rows. */
enum class YomitanExportHeader {
    SETTINGS,
    DICTIONARY_COLLECTION,
    ;

    companion object {
        /** The caller supplies a byte-bounded UTF-8 stream positioned after any BOM. */
        fun read(input: InputStream): YomitanExportHeader? {
            val json = RawJsonScanner(input)
            json.beginObject()
            repeat(8) {
                if (!json.hasNext()) return null
                when (json.nextName()) {
                    "formatName" -> if (json.peek() == '"'.code.toByte()) {
                        if (json.nextString() == "dexie") return DICTIONARY_COLLECTION
                    } else json.skipValue()
                    "options" -> if (hasMember(json, "profiles", '[')) return SETTINGS
                    "data" -> if (hasMember(json, "databaseName", '"', "dict")) return DICTIONARY_COLLECTION
                    else -> json.skipValue()
                }
            }
            return null
        }

        private fun hasMember(json: RawJsonScanner, name: String, token: Char, value: String? = null): Boolean {
            if (json.peek() != '{'.code.toByte()) {
                json.skipValue()
                return false
            }
            json.beginObject()
            while (json.hasNext()) {
                if (json.nextName() == name && json.peek() == token.code.toByte()) {
                    if (value == null || json.nextString() == value) return true
                } else {
                    json.skipValue()
                }
            }
            json.endObject()
            return false
        }
    }
}
