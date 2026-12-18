package dev.skyfall.portal.ui

import android.os.Bundle
import dev.skyfall.portal.databinding.ActivityDeepLinkLabBinding
import dev.skyfall.portal.deeplinks.DeepLinkInspector
import androidx.appcompat.app.AppCompatActivity

class DeepLinkLabActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDeepLinkLabBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDeepLinkLabBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.editTargetPackage.setText(packageName)

        binding.btnInspectManifest.setOnClickListener {
            val pkg = binding.editTargetPackage.text.toString().trim()
            runCatching {
                DeepLinkInspector.discoverManifestLinks(this, pkg).toString(2)
            }.onSuccess { json ->
                binding.txtDeepLinkOutput.text = json
            }.onFailure { err ->
                binding.txtDeepLinkOutput.text = "Error: ${err.message}"
            }
        }

        binding.btnResolveUri.setOnClickListener {
            val pkg = binding.editTargetPackage.text.toString().trim()
            val uri = binding.editCandidateUri.text.toString().trim()
            runCatching {
                DeepLinkInspector.resolveCandidateUri(this, pkg, uri).toString(2)
            }.onSuccess { json ->
                binding.txtDeepLinkOutput.text = json
            }.onFailure { err ->
                binding.txtDeepLinkOutput.text = "Error: ${err.message}"
            }
        }
    }
}
