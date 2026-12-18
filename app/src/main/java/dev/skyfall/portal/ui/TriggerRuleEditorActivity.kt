package dev.skyfall.portal.ui

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import dev.skyfall.portal.databinding.ActivityTriggerRuleEditorBinding
import dev.skyfall.portal.triggers.ThresholdComparison
import dev.skyfall.portal.triggers.TriggerEngine
import dev.skyfall.portal.triggers.TriggerRule
import dev.skyfall.portal.triggers.TriggerSource

class TriggerRuleEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTriggerRuleEditorBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TriggerEngine.init(this)
        binding = ActivityTriggerRuleEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }

        val sources = TriggerSource.entries.map { it.name }
        binding.spinnerSource.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, sources)

        binding.btnSaveRule.setOnClickListener {
            saveRule()
        }
    }

    private fun saveRule() {
        val name = binding.editRuleName.text.toString().trim()
        val prompt = binding.editPromptTemplate.text.toString().trim()
        val source = TriggerSource.entries[binding.spinnerSource.selectedItemPosition]
        val pkgFilter = binding.editPackageFilter.text.toString().trim().takeIf { it.isNotBlank() }
        val textFilter = binding.editTextFilter.text.toString().trim().takeIf { it.isNotBlank() }
        val cooldown = binding.editCooldown.text.toString().toIntOrNull() ?: 0
        val numericParam = binding.editNumericParam.text.toString().toIntOrNull()

        val rule = TriggerRule(
            name = name,
            source = source,
            promptTemplate = prompt,
            packageFilter = pkgFilter,
            textFilter = textFilter,
            cooldownSeconds = cooldown,
            delayMinutes = if (source == TriggerSource.TIME_DELAY) numericParam else null,
            thresholdComparison = if (source == TriggerSource.BATTERY_LEVEL_CHANGED) ThresholdComparison.BELOW_OR_EQUAL else null,
            thresholdValue = if (source == TriggerSource.BATTERY_LEVEL_CHANGED) numericParam else null,
            dailyHour = if (source == TriggerSource.TIME_DAILY || source == TriggerSource.TIME_WEEKLY) {
                (numericParam ?: 900) / 100
            } else null,
            dailyMinute = if (source == TriggerSource.TIME_DAILY || source == TriggerSource.TIME_WEEKLY) {
                (numericParam ?: 900) % 100
            } else null,
            weekdays = if (source == TriggerSource.TIME_WEEKLY) listOf(1, 2, 3, 4, 5) else emptyList(),
        )

        runCatching {
            TriggerEngine.saveRule(rule)
        }.onSuccess {
            Toast.makeText(this, "Trigger rule saved", Toast.LENGTH_SHORT).show()
            finish()
        }.onFailure { err ->
            Toast.makeText(this, err.message ?: "Invalid rule", Toast.LENGTH_LONG).show()
        }
    }
}
