package dev.hotwire.navigation.tabs

import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.fragment.app.FragmentContainerView
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.bottomnavigation.BottomNavigationView
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.navigation.R
import dev.hotwire.navigation.activities.HotwireActivity
import dev.hotwire.navigation.navigator.NavigatorConfiguration
import dev.hotwire.navigation.navigator.NavigatorHost
import dev.hotwire.navigation.util.applyDefaultImeWindowInsets
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class HotwireBottomNavigationControllerTest {

    private lateinit var activity: TabsActivity

    @Before
    fun setUp() {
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

    private fun loadPathConfiguration(assetFilePath: String) {
        Hotwire.loadPathConfiguration(
            context = ApplicationProvider.getApplicationContext(),
            location = PathConfiguration.Location(assetFilePath = assetFilePath)
        )
    }

    // Long enough for the animation that shows or hides the bottom navigation
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

    class TabsActivity : HotwireActivity() {
        lateinit var root: LinearLayout
        lateinit var bottomNavigationView: BottomNavigationView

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

            HotwireBottomNavigationController(
                activity = this,
                view = bottomNavigationView
            ).load(tabs)
        }
    }

    // Robolectric doesn't have system bars, so answer each request for insets here.
    private class RootView(activity: TabsActivity) : LinearLayout(activity) {
        @Deprecated("Deprecated in Java")
        override fun requestFitSystemWindows() {
            post {
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION_BAR))
                    .build()
                ViewCompat.dispatchApplyWindowInsets(this, insets)
            }
        }
    }

    companion object {
        private const val NAVIGATION_BAR = 126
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
