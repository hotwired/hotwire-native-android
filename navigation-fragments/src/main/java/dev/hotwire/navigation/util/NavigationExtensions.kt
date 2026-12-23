package dev.hotwire.navigation.util

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import androidx.annotation.AttrRes
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.descendants
import androidx.navigation.NavBackStackEntry
import com.google.android.material.bottomnavigation.BottomNavigationView
import dev.hotwire.navigation.R
import dev.hotwire.navigation.navigator.location

fun Toolbar.displayBackButton() {
    navigationIcon = ContextCompat.getDrawable(context, R.drawable.ic_back)
    setNavigationContentDescription(R.string.hotwire_toolbar_back)
}

fun Toolbar.displayBackButtonAsCloseIcon() {
    navigationIcon = ContextCompat.getDrawable(context, R.drawable.ic_close)
    setNavigationContentDescription(R.string.hotwire_toolbar_close)
}

/**
 * Adds space at the bottom of the view so the keyboard and the system
 * navigation bar don't cover its content.
 *
 * A visible [BottomNavigationView] draws its background behind the system
 * navigation bar and adds its own space, so only the keyboard is handled then.
 * Call [ViewCompat.requestApplyInsets] if you show or hide it yourself.
 */
fun View.applyDefaultImeWindowInsets() {
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val ime = insets.getInsets(Type.ime())
        val navigationBar = insets.getInsets(Type.navigationBars())

        // Child views still get the keyboard's inset, so they know it's open
        if (ime.bottom >= navigationBar.bottom || v.rootView.showsBottomNavigation()) {
            v.setPadding(ime.left, ime.top, ime.right, ime.bottom)
            insets
        } else {
            v.setPadding(ime.left, ime.top, ime.right, navigationBar.bottom)

            // The space is already added, so child views and web pages
            // that use safe area insets shouldn't add it again.
            insets.inset(0, 0, 0, navigationBar.bottom)
        }
    }
}

private fun View.showsBottomNavigation(): Boolean {
    return this is ViewGroup && descendants.any { it is BottomNavigationView && it.isShown }
}

internal val NavBackStackEntry?.location: String?
    get() = this?.arguments?.location

internal fun Context.colorFromThemeAttr(
    @AttrRes attrColor: Int,
    typedValue: TypedValue = TypedValue(),
    resolveRefs: Boolean = true
): Int {
    theme.resolveAttribute(attrColor, typedValue, resolveRefs)
    val attr = obtainStyledAttributes(typedValue.data, intArrayOf(attrColor))
    val attrValue = attr.getColor(0, -1)
    attr.recycle()

    return attrValue
}
