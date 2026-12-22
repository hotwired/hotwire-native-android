package dev.hotwire.navigation.fragments

import androidx.fragment.app.Fragment
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dev.hotwire.core.turbo.visit.VisitResponse

/**
 * Holds onto fragment-level state data.
 */
class HotwireFragmentViewModel : ViewModel() {
    val title: MutableLiveData<String> = MutableLiveData()

    /**
     * The response to render the next time the destination visits its location,
     * instead of requesting it.
     */
    internal var visitResponse: VisitResponse? = null

    /**
     * Set's the Fragment destination's title.
     */
    fun setTitle(newTitle: String) {
        title.value = newTitle
    }

    companion object {
        fun get(location: String, fragment: Fragment): HotwireFragmentViewModel {
            return ViewModelProvider(fragment).get(
                location, HotwireFragmentViewModel::class.java
            )
        }
    }
}
