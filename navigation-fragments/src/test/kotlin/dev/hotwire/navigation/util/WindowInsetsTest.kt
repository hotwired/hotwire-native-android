package dev.hotwire.navigation.util

import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.isVisible
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WindowInsetsTest {

    private lateinit var root: FrameLayout
    private lateinit var container: FrameLayout
    private lateinit var bottomNavigation: BottomNavigationView
    private lateinit var pageInsets: WindowInsetsCompat

    @Before
    fun setUp() {
        val activity = Robolectric.buildActivity(ThemedActivity::class.java).setup().visible().get()

        bottomNavigation = BottomNavigationView(activity)
        container = FrameLayout(activity)
        root = FrameLayout(activity).apply {
            addView(View(activity).also { page ->
                ViewCompat.setOnApplyWindowInsetsListener(page) { _, insets -> insets.also { pageInsets = it } }
            })
            addView(container)
            applyDefaultImeWindowInsets()
        }
        activity.setContentView(root)
    }

    @Test
    fun `the system navigation bar's space is added once`() {
        dispatch(keyboard = 0)

        assertThat(root.paddingBottom).isEqualTo(NAVIGATION_BAR)
        assertThat(pageInsets.getInsets(Type.navigationBars())).isEqualTo(Insets.NONE)
        assertThat(pageInsets.getInsets(Type.statusBars())).isEqualTo(Insets.of(0, STATUS_BAR, 0, 0))
    }

    @Test
    fun `the keyboard covers the system navigation bar, so only its space is added and the page still gets its inset`() {
        dispatch(keyboard = KEYBOARD)

        assertThat(root.paddingBottom).isEqualTo(KEYBOARD)
        assertThat(pageInsets.getInsets(Type.ime()).bottom).isEqualTo(KEYBOARD)
    }

    @Test
    fun `a visible bottom navigation adds the system navigation bar's space itself`() {
        container.addView(bottomNavigation)

        dispatch(keyboard = 0)
        assertThat(root.paddingBottom).isZero()
        assertThat(pageInsets.getInsets(Type.systemBars()).bottom).isEqualTo(NAVIGATION_BAR)

        // Such as a tab bar in a screen that isn't shown now
        container.isVisible = false
        dispatch(keyboard = 0)
        assertThat(root.paddingBottom).isEqualTo(NAVIGATION_BAR)
    }

    private fun dispatch(keyboard: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(Type.statusBars(), Insets.of(0, STATUS_BAR, 0, 0))
            .setInsets(Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION_BAR))
            .setInsets(Type.ime(), Insets.of(0, 0, 0, keyboard))
            .setVisible(Type.ime(), keyboard > 0)
            .build()
        ViewCompat.dispatchApplyWindowInsets(root, insets)
    }

    class ThemedActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(com.google.android.material.R.style.Theme_Material3_Light_NoActionBar)
            super.onCreate(savedInstanceState)
        }
    }

    companion object {
        private const val STATUS_BAR = 50
        private const val NAVIGATION_BAR = 126
        private const val KEYBOARD = 900
    }
}
