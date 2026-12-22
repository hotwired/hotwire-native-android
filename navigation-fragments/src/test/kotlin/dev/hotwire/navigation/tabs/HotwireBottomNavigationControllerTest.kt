package dev.hotwire.navigation.tabs

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentContainerView
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.bottomnavigation.BottomNavigationView
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.navigation.R
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.navigator.NavigatorConfiguration
import dev.hotwire.navigation.navigator.NavigatorHost
import dev.hotwire.navigation.tabs.HotwireBottomNavigationController.Visibility
import dev.hotwire.navigation.util.applyDefaultImeWindowInsets
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class HotwireBottomNavigationControllerTest {

    private lateinit var activity: TabsActivity

    @Before
    fun setUp() {
        // Let animations take as long as they do on a device
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(FRAME)

        loadPathConfiguration("json/modal-configuration.json")
        activity = Robolectric.buildActivity(TabsActivity::class.java).setup().visible().get()
        idle()
    }

    @After
    fun tearDown() {
        loadPathConfiguration("json/empty-configuration.json")
    }

    @Test
    fun `the system navigation bar's space moves to the page while a modal hides the bottom navigation`() {
        assertThat(activity.root.paddingBottom).isZero()
        assertThat(activity.bottomNavigationView.paddingBottom).isEqualTo(NAVIGATION_BAR)

        activity.navigator.route(MODAL_LOCATION)
        idle()
        assertThat(activity.root.paddingBottom).isEqualTo(NAVIGATION_BAR)

        activity.navigator.pop()
        idle()
        assertThat(activity.root.paddingBottom).isZero()
        assertThat(activity.bottomNavigationView.paddingBottom).isEqualTo(NAVIGATION_BAR)
    }

    @Test
    fun `the bottom navigation is shown when a modal closes while it's still being hidden`() {
        activity.navigator.route(MODAL_LOCATION)
        idleUntilMoving()

        activity.navigator.pop()
        idle()

        assertShown()
    }

    @Test
    fun `the bottom navigation is shown when the keyboard closes while it's still being hidden`() {
        activity.setKeyboardVisible(true)
        idleUntilMoving()

        activity.setKeyboardVisible(false)
        idle()

        assertShown()
    }

    @Test
    fun `the bottom navigation is hidden from where it is when it's still being shown`() {
        controller.visibility = Visibility.HIDDEN
        idle()
        assertHidden()

        controller.visibility = Visibility.DEFAULT
        idleUntilMoving()
        val translationY = bottomNavigationView.translationY

        controller.visibility = Visibility.HIDDEN
        idle(frames = 1)
        assertThat(bottomNavigationView.translationY).isGreaterThanOrEqualTo(translationY)

        idle()
        assertHidden()
    }

    @Test
    fun `the bottom navigation can change direction more than once`() {
        controller.visibility = Visibility.HIDDEN
        idleUntilMoving()
        val hiding = bottomNavigationView.translationY

        controller.visibility = Visibility.DEFAULT
        idle(frames = 6)
        val showing = bottomNavigationView.translationY
        assertThat(showing).isStrictlyBetween(0f, hiding)

        controller.visibility = Visibility.HIDDEN
        idle(frames = 6)
        assertThat(bottomNavigationView.translationY).isGreaterThan(showing)

        controller.visibility = Visibility.DEFAULT
        idle()
        assertShown()
    }

    @Test
    fun `hiding the bottom navigation again doesn't restart the animation`() {
        activity.setKeyboardVisible(true)
        idleUntilMoving()
        val translationY = bottomNavigationView.translationY

        activity.setKeyboardVisible(true)
        controller.visibility = Visibility.HIDDEN
        idle(frames = 1)
        assertThat(bottomNavigationView.translationY).isGreaterThan(translationY)

        idle(frames = 8)
        assertHidden()
    }

    private val controller get() = activity.controller
    private val bottomNavigationView get() = activity.bottomNavigationView

    private fun assertShown() {
        assertThat(bottomNavigationView.isVisible).isTrue()
        assertThat(bottomNavigationView.translationY).isZero()
        assertThat(bottomNavigationView.paddingBottom).isEqualTo(NAVIGATION_BAR)
        assertThat(activity.root.paddingBottom).isZero()
    }

    private fun assertHidden() {
        assertThat(bottomNavigationView.isVisible).isFalse()
        assertThat(activity.root.paddingBottom).isEqualTo(NAVIGATION_BAR)
    }

    // Stops halfway through the animation that shows or hides the bottom navigation
    private fun idleUntilMoving() {
        idle(frames = 6)
        assertThat(bottomNavigationView.isVisible).isTrue()
        assertThat(bottomNavigationView.translationY)
            .isStrictlyBetween(0f, bottomNavigationView.height.toFloat())
    }

    private fun loadPathConfiguration(assetFilePath: String) {
        Hotwire.loadPathConfiguration(
            context = ApplicationProvider.getApplicationContext(),
            location = PathConfiguration.Location(assetFilePath = assetFilePath)
        )
    }

    // Long enough for the animation that shows or hides the bottom navigation
    private fun idle(frames: Int = 60) = repeat(frames) {
        shadowOf(Looper.getMainLooper()).idleFor(FRAME)
    }

    class TabsActivity : HotwireActivity() {
        lateinit var root: LinearLayout
        lateinit var bottomNavigationView: BottomNavigationView
        lateinit var controller: HotwireBottomNavigationController
        var isKeyboardVisible = false
            private set

        fun setKeyboardVisible(visible: Boolean) {
            isKeyboardVisible = visible
            ViewCompat.requestApplyInsets(root)
        }

        val navigator get() = (supportFragmentManager.findFragmentById(HOST_ID) as NavigatorHost).navigator

        override fun navigatorConfigurations() = tabs.navigatorConfigurations

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(com.google.android.material.R.style.Theme_Material3_Light_NoActionBar)
            super.onCreate(savedInstanceState)

            bottomNavigationView = BottomNavigationView(this)
            root = RootView(this).apply {
                addView(FragmentContainerView(context).apply { id = HOST_ID })
                addView(bottomNavigationView)
                applyDefaultImeWindowInsets()
            }
            setContentView(root)
            supportFragmentManager.beginTransaction().add(HOST_ID, NavigatorHost()).commitNow()

            controller = HotwireBottomNavigationController(
                activity = this,
                view = bottomNavigationView
            )
            controller.load(tabs)
        }
    }

    // Robolectric doesn't have system bars, so answer each request for insets here.
    private class RootView(private val activity: TabsActivity) : LinearLayout(activity) {
        @Deprecated("Deprecated in Java")
        override fun requestFitSystemWindows() {
            post {
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION_BAR))
                    .setVisible(Type.ime(), activity.isKeyboardVisible)
                    .build()
                ViewCompat.dispatchApplyWindowInsets(this, insets)
            }
        }
    }

    companion object {
        private const val NAVIGATION_BAR = 126
        private val FRAME = Duration.ofMillis(16)
        private const val MODAL_LOCATION = "https://example.com/modal"
        private val HOST_ID = View.generateViewId()

        private val tabs = listOf(
            HotwireBottomTab(
                title = "Tab",
                iconResId = R.drawable.ic_back,
                configuration = NavigatorConfiguration("tab", "https://example.com/tab", HOST_ID)
            )
        )
    }
}
