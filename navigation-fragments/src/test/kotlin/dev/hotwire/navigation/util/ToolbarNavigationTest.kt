package dev.hotwire.navigation.util

import android.os.Build
import androidx.appcompat.widget.Toolbar
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.R])
class ToolbarNavigationTest {
    private lateinit var toolbar: Toolbar

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.setTheme(androidx.appcompat.R.style.Theme_AppCompat)
        toolbar = Toolbar(context)
    }

    @Test
    fun `back button has a content description`() {
        toolbar.displayBackButton()

        assertEquals("Back", toolbar.navigationContentDescription)
    }

    @Test
    fun `close button has a content description`() {
        toolbar.displayBackButtonAsCloseIcon()

        assertEquals("Close", toolbar.navigationContentDescription)
    }
}
