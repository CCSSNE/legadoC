package io.legado.app.ui.book.read.config

import android.os.Bundle
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.databinding.ActivityBgmSettingsBinding
import io.legado.app.utils.viewbindingdelegate.viewBinding

/** 背景音乐设置页。 */
class BgmSettingsActivity : BaseActivity<ActivityBgmSettingsBinding>() {

    override val binding by viewBinding(ActivityBgmSettingsBinding::inflate)

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, BgmPrefFragment())
                .commit()
        }
    }
}
