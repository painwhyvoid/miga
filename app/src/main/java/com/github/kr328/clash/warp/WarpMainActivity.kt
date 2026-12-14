package com.github.kr328.clash.warp

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.github.kr328.clash.R
import com.google.android.material.bottomnavigation.BottomNavigationView

class WarpMainActivity : AppCompatActivity() {

    private val homeFragment by lazy { HomeFragment() }
    private val routingFragment by lazy { RoutingFragment() }
    private val byeDpiFragment by lazy { ByeDpiFragment() }
    private val settingsFragment by lazy { SettingsFragment() }

    private var activeTag = TAG_HOME

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_warp_main)
        SubscriptionUpdateWorker.schedulePeriodic(applicationContext)

        val ambientGlowView: View = findViewById(R.id.ambientGlowView)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ambientGlowView.setRenderEffect(
                RenderEffect.createBlurEffect(60f, 60f, Shader.TileMode.CLAMP)
            )
        }

        val floatingNavCard: View = findViewById(R.id.floatingNavCard)
        val fragmentContainer: View = findViewById(R.id.fragmentContainer)
        ViewCompat.setOnApplyWindowInsetsListener(fragmentContainer) { v, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(sysBars.left, sysBars.top, sysBars.right, 0)
            val params = floatingNavCard.layoutParams as? android.widget.FrameLayout.LayoutParams
            if (params != null) {
                val baseMargin = (12 * resources.displayMetrics.density).toInt()
                params.bottomMargin = baseMargin + sysBars.bottom
                floatingNavCard.layoutParams = params
            }
            insets
        }

        val bottomNav: BottomNavigationView = findViewById(R.id.bottomNav)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.fragmentContainer, settingsFragment, TAG_SETTINGS).hide(settingsFragment)
                .add(R.id.fragmentContainer, byeDpiFragment, TAG_BYEDPI).hide(byeDpiFragment)
                .add(R.id.fragmentContainer, routingFragment, TAG_ROUTING).hide(routingFragment)
                .add(R.id.fragmentContainer, homeFragment, TAG_HOME)
                .commit()
        } else {
            activeTag = savedInstanceState.getString(STATE_ACTIVE_TAG, TAG_HOME)
        }

        bottomNav.setOnItemSelectedListener { item ->
            val targetTag = when (item.itemId) {
                R.id.nav_home -> TAG_HOME
                R.id.nav_routing -> TAG_ROUTING
                R.id.nav_byedpi -> TAG_BYEDPI
                R.id.nav_settings -> TAG_SETTINGS
                else -> return@setOnItemSelectedListener false
            }
            switchTab(targetTag)
            true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ACTIVE_TAG, activeTag)
    }

    private fun switchTab(targetTag: String) {
        if (targetTag == activeTag) return
        AppLogger.ui("Переход на вкладку: $activeTag -> $targetTag")
        val fm = supportFragmentManager
        val current: Fragment? = fm.findFragmentByTag(activeTag)
        val target: Fragment? = fm.findFragmentByTag(targetTag)
        val tx = fm.beginTransaction()
        if (current != null) tx.hide(current)
        if (target != null) tx.show(target)
        tx.commit()
        activeTag = targetTag
    }

    companion object {
        private const val TAG_HOME = "tab_home"
        private const val TAG_ROUTING = "tab_routing"
        private const val TAG_BYEDPI = "tab_byedpi"
        private const val TAG_SETTINGS = "tab_settings"
        private const val STATE_ACTIVE_TAG = "active_tag"
    }
}
