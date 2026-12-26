package com.example.dokkanezahelper

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

class SequenceActivity : AppCompatActivity() {
    private data class ActionEditor(
        val card: LinearLayout,
        val title: TextView,
        val phrase: EditText,
        val centerTap: CheckBox,
        val delaySeconds: EditText
    )

    private val actionEditors = mutableListOf<ActionEditor>()
    private lateinit var sequenceList: LinearLayout
    private lateinit var editorPanel: LinearLayout
    private lateinit var sequenceName: EditText
    private lateinit var actionList: LinearLayout
    private var editingId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
            setBackgroundColor(getColor(R.color.dokkan_background))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(page)
        }
        setContentView(scroll)
        scroll.applySystemBarInsets()

        page.addView(actionButton("←  INDIETRO", R.color.dokkan_surface, R.color.white) { finish() }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(18) }
        })
        page.addView(label("SEQUENZE CUSTOM", 23, R.color.white, bold = true))
        page.addView(label("Crea un flusso di schermate riconosciute tramite OCR e scegli quale avviare dal dock flottante.", 14, R.color.dokkan_text_muted).apply {
            setPadding(0, dp(8), 0, dp(16))
        })
        page.addView(label("Per ogni azione inserisci il testo visibile da riconoscere, dove toccare e l’eventuale attesa prima del tap.", 13, R.color.dokkan_text_muted).apply {
            setPadding(0, 0, 0, dp(16))
        })

        page.addView(sectionTitle("LE TUE SEQUENZE"))
        sequenceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(sequenceList)

        page.addView(actionButton("＋  CREA SEQUENZA", R.color.dokkan_gold, R.color.dokkan_background) {
            startNewSequence()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) }
        })

        editorPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = getDrawable(R.drawable.bg_dokkan_card)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        page.addView(editorPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        refreshSequences()
    }

    override fun onResume() {
        super.onResume()
        if (::sequenceList.isInitialized) refreshSequences()
    }

    private fun refreshSequences() {
        sequenceList.removeAllViews()
        val selectedId = SequenceRepository.getSelectedId(this)
        addSequenceCard(
            id = SequenceRepository.BUILT_IN_ID,
            name = SequenceRepository.BUILT_IN_NAME,
            details = "Fight → Start → Bonus → OK → OK → Next Level",
            isSelected = selectedId == SequenceRepository.BUILT_IN_ID,
            isBuiltIn = true
        )
        SequenceRepository.all(this).forEachIndexed { index, sequence ->
            val details = sequence.actions.mapIndexed { actionIndex, action ->
                "${actionIndex + 1}. ${action.screenText}"
            }.joinToString("  ·  ")
            addSequenceCard(
                sequence.id,
                sequence.name,
                "${sequence.actions.size} azioni  ·  $details",
                selectedId == sequence.id,
                isBuiltIn = false,
                ordinal = index + 2
            )
        }
    }

    private fun addSequenceCard(
        id: String,
        name: String,
        details: String,
        isSelected: Boolean,
        isBuiltIn: Boolean,
        ordinal: Int = 1
    ) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_dokkan_card)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        sequenceList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = TextView(this).apply {
            text = if (isBuiltIn) "EZA\n01" else "SEQ\n${ordinal.toString().padStart(2, '0')}"
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.dokkan_background))
            textSize = 9f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = getDrawable(R.drawable.bg_dokkan_badge)
        }
        titleRow.addView(badge, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })
        titleRow.addView(label(name, 17, R.color.white, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        if (isSelected) {
            titleRow.addView(label("ATTIVA", 10, R.color.dokkan_gold, bold = true))
        }
        card.addView(titleRow)
        card.addView(label(details, 12, R.color.dokkan_text_muted).apply {
            setPadding(0, dp(10), 0, dp(12))
            maxLines = 3
        })

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val choose = actionButton(if (isSelected) "SELEZIONATA" else "USA QUESTA", R.color.dokkan_gold, R.color.dokkan_background) {
            SequenceRepository.select(this, id)
            refreshSequences()
            Toast.makeText(this, "Sequenza selezionata: $name", Toast.LENGTH_SHORT).show()
        }
        choose.isEnabled = !isSelected
        choose.alpha = if (isSelected) 0.55f else 1f
        buttons.addView(choose, LinearLayout.LayoutParams(0, dp(44), 1f))

        if (!isBuiltIn) {
            buttons.addView(actionButton("MODIFICA", R.color.dokkan_surface_light, R.color.white) {
                SequenceRepository.find(this, id)?.let(::editSequence)
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(6) })
            buttons.addView(actionButton("ELIMINA", R.color.dokkan_red, R.color.white) {
                confirmDelete(id, name)
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(6) })
        }
        card.addView(buttons)
    }

    private fun startNewSequence() {
        editingId = null
        editorPanel.removeAllViews()
        actionEditors.clear()
        editorPanel.visibility = View.VISIBLE
        editorPanel.addView(sectionTitle("NUOVA SEQUENZA"))
        sequenceName = textField("Nome della sequenza").also(editorPanel::addView)
        actionList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        editorPanel.addView(actionList)
        addActionEditor()
        addEditorButtons()
        editorPanel.requestFocus()
    }

    private fun editSequence(sequence: CustomSequence) {
        editingId = sequence.id
        editorPanel.removeAllViews()
        actionEditors.clear()
        editorPanel.visibility = View.VISIBLE
        editorPanel.addView(sectionTitle("MODIFICA SEQUENZA"))
        sequenceName = textField("Nome della sequenza").apply { setText(sequence.name) }
        editorPanel.addView(sequenceName)
        actionList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        editorPanel.addView(actionList)
        sequence.actions.forEach(::addActionEditor)
        addEditorButtons()
        editorPanel.requestFocus()
    }

    private fun addEditorButtons() {
        editorPanel.addView(actionButton("＋  AGGIUNGI AZIONE", R.color.dokkan_surface_light, R.color.white) {
            if (actionEditors.size >= 30) {
                Toast.makeText(this, "Massimo 30 azioni per sequenza", Toast.LENGTH_SHORT).show()
            } else {
                addActionEditor()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) }
        })
        editorPanel.addView(actionButton("SALVA SEQUENZA", R.color.dokkan_gold, R.color.dokkan_background) {
            saveSequence()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(12) }
        })
        editorPanel.addView(actionButton("ANNULLA", R.color.dokkan_surface, R.color.white) {
            editorPanel.visibility = View.GONE
            editingId = null
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(6) }
        })
    }

    private fun addActionEditor(action: SequenceAction? = null) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_dokkan_note)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val phrase = textField("Testo da cercare sullo schermo").apply {
            setText(action?.screenText.orEmpty())
        }
        val centerTap = CheckBox(this).apply {
            text = "Tocca il centro dello schermo"
            setTextColor(getColor(R.color.white))
            buttonTintList = ColorStateList.valueOf(getColor(R.color.dokkan_gold))
            isChecked = action?.tapCenter ?: false
        }
        val delay = textField("Attesa prima del tocco (secondi, 0–30)", number = true).apply {
            setText(action?.delaySeconds?.takeIf { it > 0 }?.toString().orEmpty())
        }
        val title = label("", 12, R.color.dokkan_gold, bold = true)
        val row = ActionEditor(card, title, phrase, centerTap, delay)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(title, LinearLayout.LayoutParams(-1, -2))
        card.addView(header)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        controls.addView(actionButton("↑  SU", R.color.dokkan_surface_light, R.color.white) { moveAction(row, -1) }.apply {
            contentDescription = "Sposta azione in alto"
        },
            LinearLayout.LayoutParams(0, dp(38), 1f))
        controls.addView(actionButton("↓  GIÙ", R.color.dokkan_surface_light, R.color.white) { moveAction(row, 1) }.apply {
            contentDescription = "Sposta azione in basso"
        },
            LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(6) })
        controls.addView(actionButton("ELIMINA", R.color.dokkan_red, R.color.white) { removeAction(row) }.apply {
            contentDescription = "Rimuovi azione"
        },
            LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(6) })
        card.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        card.addView(phrase)
        card.addView(centerTap)
        card.addView(delay)
        actionList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        actionEditors.add(row)
        updateActionNumbers()
    }

    private fun moveAction(action: ActionEditor, offset: Int) {
        val from = actionEditors.indexOf(action)
        if (from < 0) return
        val to = (from + offset).coerceIn(0, actionEditors.lastIndex)
        if (from == to) return
        actionEditors.removeAt(from)
        actionEditors.add(to, action)
        actionList.removeView(action.card)
        actionList.addView(action.card, to)
        updateActionNumbers()
    }

    private fun removeAction(action: ActionEditor) {
        actionEditors.remove(action)
        actionList.removeView(action.card)
        updateActionNumbers()
    }

    private fun updateActionNumbers() {
        actionEditors.forEachIndexed { index, action -> action.title.text = "AZIONE ${index + 1}" }
    }

    private fun saveSequence() {
        val name = sequenceName.text.toString().trim()
        if (name.isBlank()) {
            sequenceName.error = "Inserisci un nome"
            return
        }
        if (actionEditors.isEmpty()) {
            Toast.makeText(this, "Aggiungi almeno un’azione", Toast.LENGTH_SHORT).show()
            return
        }
        val customSequences = SequenceRepository.all(this)
        if (name.equals(SequenceRepository.BUILT_IN_NAME, ignoreCase = true) ||
            customSequences.any { it.id != editingId && it.name.equals(name, ignoreCase = true) }
        ) {
            sequenceName.error = "Esiste già una sequenza con questo nome"
            return
        }

        val actions = mutableListOf<SequenceAction>()
        actionEditors.forEachIndexed { index, row ->
            val phrase = row.phrase.text.toString().trim()
            if (phrase.isBlank()) {
                row.phrase.error = "Inserisci il testo da riconoscere"
                row.phrase.requestFocus()
                return
            }
            val delay = row.delaySeconds.text.toString().toIntOrNull() ?: 0
            if (delay !in 0..30) {
                row.delaySeconds.error = "Inserisci un valore da 0 a 30"
                row.delaySeconds.requestFocus()
                return
            }
            actions.add(SequenceAction(phrase, row.centerTap.isChecked, delay))
        }
        if (actions.size != actionEditors.size) return

        val sequence = CustomSequence(editingId ?: SequenceRepository.newId(), name, actions)
        SequenceRepository.save(this, sequence)
        editorPanel.visibility = View.GONE
        editingId = null
        refreshSequences()
        Toast.makeText(this, "Sequenza salvata. Selezionala per usarla.", Toast.LENGTH_LONG).show()
    }

    private fun confirmDelete(id: String, name: String) {
        AlertDialog.Builder(this)
            .setTitle("Eliminare la sequenza?")
            .setMessage("“$name” verrà rimossa. Se era selezionata, tornerà attiva la sequenza EZA Standard.")
            .setNegativeButton("ANNULLA", null)
            .setPositiveButton("ELIMINA") { _, _ ->
                SequenceRepository.delete(this, id)
                refreshSequences()
            }
            .show()
    }

    private fun textField(hintText: String, number: Boolean = false) = EditText(this).apply {
        hint = hintText
        setTextColor(getColor(R.color.white))
        setHintTextColor(getColor(R.color.dokkan_text_muted))
        textSize = 14f
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = getDrawable(R.drawable.bg_dokkan_input)
        inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        if (!number) setSingleLine(true)
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) }
    }

    private fun actionButton(text: String, backgroundColor: Int, textColor: Int, action: () -> Unit) =
        MaterialButton(this).apply {
            this.text = text
            setTextColor(getColor(textColor))
            textSize = 12f
            isAllCaps = false
            cornerRadius = dp(12)
            backgroundTintList = ColorStateList.valueOf(getColor(backgroundColor))
            insetTop = 0
            insetBottom = 0
            setOnClickListener { action() }
        }

    private fun sectionTitle(text: String) = label(text, 15, R.color.dokkan_gold, bold = true).apply {
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        setTextColor(getColor(color))
        textSize = size.toFloat()
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}









