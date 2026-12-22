package dev.hotwire.navigation.navigator

import android.annotation.SuppressLint
import android.os.Bundle
import dev.hotwire.core.turbo.nav.PresentationContext
import dev.hotwire.navigation.logging.logError

internal const val ARG_LOCATION = "location"
internal const val ARG_CURRENT_LOCATION = "current-location"
internal const val ARG_NAVIGATOR_NAME = "navigator-name"
internal const val ARG_PRESENTATION_CONTEXT = "presentation-context"

internal val Bundle.location
    get() = getString(ARG_LOCATION)

/**
 * The URL the page has now. It can be different from the [location] it was opened with.
 */
internal var Bundle.currentLocation
    get() = getString(ARG_CURRENT_LOCATION)
    set(value) = putString(ARG_CURRENT_LOCATION, value)

internal val Bundle.navigatorName
    get() = getString(ARG_NAVIGATOR_NAME)

internal val Bundle.presentationContext
    @SuppressLint("DefaultLocale") get() = try {
        val value = getString(ARG_PRESENTATION_CONTEXT) ?: "default"
        PresentationContext.valueOf(value.uppercase())
    } catch (e: IllegalArgumentException) {
        logError("unknownPresentationContext", e)
        PresentationContext.DEFAULT
    }