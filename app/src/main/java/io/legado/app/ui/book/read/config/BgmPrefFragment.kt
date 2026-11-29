package io.legado.app.ui.book.read.config

import android.media.MediaPlayer
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import io.legado.app.R
import io.legado.app.help.bgm.BgmConfig
import io.legado.app.help.bgm.BgmLibrary
import io.legado.app.help.bgm.BgmPaths
import io.legado.app.lib.dialogs.showIntegerInputDialog
import io.legado.app.lib.prefs.fragment.PreferenceFragment
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefString
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 背景音乐设置页：目录、开关、音量、单首最少时长、试听、AI 匹配与提示词。
 */
class BgmPrefFragment : PreferenceFragment() {

    private var previewPlayer: MediaPlayer? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.pref_config_aloud_bgm)
        initDirEntry()
        initValueEntries()
        initPreviewEntry()
        initPromptEntries()
    }

    private val dirSelect = registerForActivityResult(HandleFileContract()) { result ->
        val uri = result.uri ?: return@registerForActivityResult
        runCatching {
            requireContext().contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        putPrefString(BgmPaths.PREF_TREE_URI, uri.toString())
        BgmPaths.invalidate()
        BgmLibrary.refresh()
        findPreference<Preference>("bgmDirPicker")?.let { refreshDirSummary(it) }
        toastOnUi(getString(R.string.bgm_dir_switched, BgmPaths.root().absolutePath))
    }

    private fun initDirEntry() {
        val preference = findPreference<Preference>("bgmDirPicker") ?: return
        refreshDirSummary(preference)
        preference.setOnPreferenceClickListener {
            dirSelect.launch {
                mode = HandleFileContract.DIR_SYS
                title = getString(R.string.bgm_dir)
            }
            true
        }
    }

    private fun refreshDirSummary(preference: Preference) {
        lifecycleScope.launch(Dispatchers.IO) {
            val root = BgmPaths.root()
            val count = BgmLibrary.entries().size
            withContext(Dispatchers.Main) {
                preference.summary = getString(
                    if (count > 0) R.string.bgm_dir_summary else R.string.bgm_dir_empty,
                    root.absolutePath,
                    count
                )
            }
        }
    }

    private fun initValueEntries() {
        bindIntPreference("aloudBgmVolume", R.string.bgm_volume_percent, 0..100, 45)
        bindIntPreference("aloudBgmMinSegmentMs", R.string.bgm_min_track, 0..600000, 60000)
    }

    private fun bindIntPreference(key: String, titleRes: Int, range: IntRange, default: Int) {
        val preference = findPreference<Preference>(key) ?: return
        preference.setOnPreferenceClickListener {
            val value = getPrefInt(key, default).coerceIn(range.first, range.last)
            showIntegerInputDialog(
                title = titleRes,
                currentValue = value,
                validRange = range,
                defaultValue = default
            ) { confirmed ->
                putPrefInt(key, confirmed)
                preference.summary = confirmed.toString()
            }
            true
        }
    }

    private fun initPreviewEntry() {
        findPreference<Preference>("bgmPreview")?.setOnPreferenceClickListener {
            releasePreview()
            lifecycleScope.launch(Dispatchers.IO) {
                val file = BgmLibrary.entries().randomOrNull()?.file
                withContext(Dispatchers.Main) {
                    if (file == null) {
                        toastOnUi(getString(R.string.bgm_preview_empty))
                        return@withContext
                    }
                    runCatching {
                        previewPlayer = MediaPlayer().apply {
                            setDataSource(file.absolutePath)
                            prepare()
                            start()
                            setOnCompletionListener { releasePreview() }
                        }
                        toastOnUi(getString(R.string.bgm_preview_playing, file.name))
                    }.onFailure {
                        toastOnUi(getString(R.string.bgm_preview_failed, it.localizedMessage ?: ""))
                    }
                }
            }
            true
        }
    }

    private fun initPromptEntries() {
        listOf(
            "aloudBgmPromptChapter" to R.string.bgm_prompt_chapter,
            "aloudBgmPromptSegments" to R.string.bgm_prompt_segments
        ).forEach { (key, titleRes) ->
            val preference = findPreference<Preference>(key) ?: return@forEach
            preference.summary = getString(R.string.bgm_prompt_summary)
            preference.setOnPreferenceClickListener {
                val current = if (key == "aloudBgmPromptChapter") BgmConfig.promptChapter
                else BgmConfig.promptSegments
                showPromptEditor(key, titleRes, current)
                true
            }
        }
    }

    private fun showPromptEditor(key: String, titleRes: Int, current: String) {
        val input = android.widget.EditText(requireContext()).apply {
            setText(current)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 8
            setPadding(24, 24, 24, 24)
        }
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle(titleRes)
            .setView(androidx.core.widget.NestedScrollView(requireContext()).apply { addView(input) })
            .setPositiveButton(R.string.ok) { _, _ ->
                putPrefString(key, input.text?.toString().orEmpty())
                toastOnUi(R.string.bgm_prompt_saved)
            }
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.bgm_prompt_reset) { _, _ ->
                putPrefString(key, "")
                toastOnUi(R.string.bgm_prompt_saved)
            }
            .show()
    }

    private fun releasePreview() {
        runCatching {
            previewPlayer?.let { player ->
                if (player.isPlaying) player.stop()
                player.release()
            }
        }
        previewPlayer = null
    }

    override fun onDestroy() {
        releasePreview()
        super.onDestroy()
    }
}
