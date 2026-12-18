package dev.skyfall.portal.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.skyfall.portal.databinding.ActivityTriggerRulesBinding
import dev.skyfall.portal.databinding.ItemTriggerRuleBinding
import dev.skyfall.portal.triggers.TriggerEngine
import dev.skyfall.portal.triggers.TriggerRule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TriggerRulesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTriggerRulesBinding
    private lateinit var adapter: RulesAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TriggerEngine.init(this)
        binding = ActivityTriggerRulesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnAddRule.setOnClickListener {
            startActivity(Intent(this, TriggerRuleEditorActivity::class.java))
        }

        adapter = RulesAdapter(
            onToggle = { rule, enabled ->
                TriggerEngine.setEnabled(rule.id, enabled)
                refreshData()
            },
            onTest = { rule ->
                val run = TriggerEngine.testRule(rule.id)
                Toast.makeText(this, "Test run: ${run.disposition.name}", Toast.LENGTH_SHORT).show()
                refreshData()
            },
            onDelete = { rule ->
                TriggerEngine.deleteRule(rule.id)
                refreshData()
            },
        )
        binding.recyclerRules.layoutManager = LinearLayoutManager(this)
        binding.recyclerRules.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        refreshData()
    }

    private fun refreshData() {
        adapter.submit(TriggerEngine.listRules())
        val runs = TriggerEngine.listRuns(20)
        if (runs.isEmpty()) {
            binding.txtRecentRuns.text = "No trigger runs yet."
        } else {
            val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
            binding.txtRecentRuns.text = runs.joinToString("\n") { run ->
                val tag = if (run.isTest) " [TEST]" else ""
                "${fmt.format(Date(run.timestamp))} ${run.ruleName}$tag -> ${run.disposition.name}: ${run.renderedPrompt}"
            }
        }
    }

    private class RulesAdapter(
        val onToggle: (TriggerRule, Boolean) -> Unit,
        val onTest: (TriggerRule) -> Unit,
        val onDelete: (TriggerRule) -> Unit,
    ) : RecyclerView.Adapter<RulesAdapter.VH>() {

        private var items: List<TriggerRule> = emptyList()

        fun submit(newItems: List<TriggerRule>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemTriggerRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val rule = items[position]
            holder.binding.txtRuleName.text = rule.name
            holder.binding.txtRuleMeta.text = "${rule.source.name} • runs=${rule.launchCount}"
            holder.binding.txtRulePrompt.text = rule.promptTemplate
            holder.binding.switchRuleEnabled.setOnCheckedChangeListener(null)
            holder.binding.switchRuleEnabled.isChecked = rule.enabled
            holder.binding.switchRuleEnabled.setOnCheckedChangeListener { _, checked ->
                onToggle(rule, checked)
            }
            holder.binding.btnTestRule.setOnClickListener { onTest(rule) }
            holder.binding.btnDeleteRule.setOnClickListener { onDelete(rule) }
        }

        class VH(val binding: ItemTriggerRuleBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
