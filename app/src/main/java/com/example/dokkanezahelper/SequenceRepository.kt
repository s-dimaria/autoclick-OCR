package com.example.dokkanezahelper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class SequenceAction(
    val screenText: String,
    val tapCenter: Boolean = false,
    val delaySeconds: Int = 0
)

data class CustomSequence(
    val id: String,
    val name: String,
    val actions: List<SequenceAction>
)

object SequenceRepository {
    const val BUILT_IN_ID = "builtin_eza"
    const val BUILT_IN_NAME = "EZA Standard"
    const val SELECTED_SEQUENCE_KEY = "selected_sequence_id"

    const val PREFS_NAME = "eza_sequences"
    const val SEQUENCES_KEY = "custom_sequences"

    fun getSelectedId(context: Context): String =
        preferences(context).getString(SELECTED_SEQUENCE_KEY, BUILT_IN_ID) ?: BUILT_IN_ID

    fun select(context: Context, id: String) {
        preferences(context).edit().putString(SELECTED_SEQUENCE_KEY, id).apply()
    }

    fun all(context: Context): List<CustomSequence> = readCustom(context)

    fun find(context: Context, id: String): CustomSequence? = readCustom(context).firstOrNull { it.id == id }

    fun save(context: Context, sequence: CustomSequence) {
        val sequences = readCustom(context).toMutableList()
        val index = sequences.indexOfFirst { it.id == sequence.id }
        if (index >= 0) sequences[index] = sequence else sequences.add(sequence)
        writeCustom(context, sequences)
    }

    fun newId(): String = UUID.randomUUID().toString()

    fun delete(context: Context, id: String) {
        writeCustom(context, readCustom(context).filterNot { it.id == id })
        if (getSelectedId(context) == id) select(context, BUILT_IN_ID)
    }

    private fun preferences(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readCustom(context: Context): List<CustomSequence> {
        val source = preferences(context).getString(SEQUENCES_KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(source)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    val actionsJson = item.getJSONArray("actions")
                    val actions = buildList {
                        for (actionIndex in 0 until actionsJson.length()) {
                            val action = actionsJson.getJSONObject(actionIndex)
                            add(
                                SequenceAction(
                                    screenText = action.optString("screenText").trim(),
                                    tapCenter = action.optBoolean("tapCenter", false),
                                    delaySeconds = action.optInt("delaySeconds", 0).coerceIn(0, 30)
                                )
                            )
                        }
                    }.filter { it.screenText.isNotBlank() }
                    val id = item.optString("id")
                    val name = item.optString("name").trim()
                    if (id.isNotBlank() && name.isNotBlank() && actions.isNotEmpty()) {
                        add(CustomSequence(id, name, actions))
                    }
                }
            }
        }.getOrElse { emptyList() }
    }

    private fun writeCustom(context: Context, sequences: List<CustomSequence>) {
        val array = JSONArray()
        sequences.forEach { sequence ->
            val actions = JSONArray()
            sequence.actions.forEach { action ->
                actions.put(
                    JSONObject()
                        .put("screenText", action.screenText)
                        .put("tapCenter", action.tapCenter)
                        .put("delaySeconds", action.delaySeconds)
                )
            }
            array.put(
                JSONObject()
                    .put("id", sequence.id)
                    .put("name", sequence.name)
                    .put("actions", actions)
            )
        }
        preferences(context).edit().putString(SEQUENCES_KEY, array.toString()).apply()
    }
}


