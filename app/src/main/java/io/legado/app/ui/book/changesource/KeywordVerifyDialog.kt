package io.legado.app.ui.book.changesource

import android.content.Context
import android.os.Bundle
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.DialogFragment
import io.legado.app.R
import io.legado.app.lib.theme.view.ThemeEditText
import io.legado.app.utils.dpToPx
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.getCompatColor

/**
 * 关键词校验配置弹窗（对齐 Z·阅读 `gt/g1` + `dialog_keyword_check_config.xml`）。
 *
 * 这不是「对已搜索结果再点一次校验」，而是换源搜索的过滤条件：
 * 配置章节名关键字 / 必含词 / 禁词后，搜索过程中对每个候选书源抓指定章节正文，
 * 只保留「找到该章 + 正文含全部必含词 + 不含任何禁词」的书源。
 *
 * 设置不落库，关闭窗口即失效（Z·阅读语义）。
 */
class KeywordVerifyDialog : DialogFragment() {

    private var binding: ConfigView? = null
    private var onSubmit: ((KeywordCheckConfig) -> Unit)? = null
    private var initialChapterTitle: String? = null

    private val Int.dp: Int get() = this.dpToPx()

    private class ConfigView(val root: LinearLayout) {
        lateinit var toolbar: Toolbar
        lateinit var chapterKey: ThemeEditText
        lateinit var mustHave: ThemeEditText
        lateinit var forbidden: ThemeEditText
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialChapterTitle = arguments?.getString(ARG_CHAPTER).orEmpty()
        onSubmit = CallbackHolder.onSubmit
    }

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): android.view.View {
        val context = requireContext()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 12.dp, 16.dp, 16.dp)
        }
        val toolbar = Toolbar(context).apply {
            setTitle(R.string.keyword_check)
            setTitleTextColor(context.getCompatColor(R.color.primaryText))
            setBackgroundColor(context.getCompatColor(R.color.background_menu))
            inflateMenu(R.menu.save)
            setOnMenuItemClickListener { item: MenuItem ->
                if (item.itemId == R.id.menu_save) {
                    submit()
                    true
                } else false
            }
        }
        root.addView(toolbar)

        fun label(res: Int) = TextView(context).apply {
            text = getString(res)
            setTextColor(context.getCompatColor(R.color.accent))
            setPadding(0, 10.dp, 0, 2.dp)
            textSize = 12f
        }
        fun input(hintRes: Int, initial: String = "") = ThemeEditText(context).apply {
            hint = getString(hintRes)
            setText(initial)
            isSingleLine = true
            textSize = 15f
        }

        root.addView(label(R.string.check_chapter_key))
        val chapterKey = input(R.string.check_chapter_key_hint, initialChapterTitle.orEmpty())
        root.addView(chapterKey)

        root.addView(label(R.string.check_must_have_words))
        val mustHave = input(R.string.check_words_hint)
        root.addView(mustHave)

        root.addView(label(R.string.check_forbidden_words))
        val forbidden = input(R.string.check_words_hint)
        root.addView(forbidden)

        root.addView(TextView(context).apply {
            text = getString(R.string.keyword_check_tip)
            setTextColor(context.getCompatColor(R.color.secondaryText))
            setPadding(0, 8.dp, 0, 0)
            textSize = 12f
        })

        binding = ConfigView(root).apply {
            this.toolbar = toolbar
            this.chapterKey = chapterKey
            this.mustHave = mustHave
            this.forbidden = forbidden
        }
        return root
    }

    private fun submit() {
        val view = binding ?: return
        val chapter = view.chapterKey.text?.toString()?.trim().orEmpty()
        if (chapter.isEmpty()) {
            context?.toastOnUi(R.string.check_chapter_key_required)
            return
        }
        val config = KeywordCheckConfig(
            chapterKey = chapter,
            mustHave = KeywordCheckConfig.parseWords(view.mustHave.text?.toString()),
            forbidden = KeywordCheckConfig.parseWords(view.forbidden.text?.toString()),
        )
        onSubmit?.invoke(config)
        dismissAllowingStateLoss()
    }

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_CHAPTER = "chapter"

        /** 临时回调，不落库；与 Z·阅读一致，关闭弹窗即失效。 */
        private object CallbackHolder {
            var onSubmit: ((KeywordCheckConfig) -> Unit)? = null
        }

        fun show(
            manager: androidx.fragment.app.FragmentManager,
            chapterTitle: String?,
            onSubmit: (KeywordCheckConfig) -> Unit
        ) {
            CallbackHolder.onSubmit = onSubmit
            KeywordVerifyDialog().apply {
                arguments = Bundle().apply { putString(ARG_CHAPTER, chapterTitle.orEmpty()) }
            }.show(manager, "keywordCheckConfig")
        }
    }
}
