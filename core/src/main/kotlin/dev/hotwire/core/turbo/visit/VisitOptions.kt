package dev.hotwire.core.turbo.visit

import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import dev.hotwire.core.turbo.util.toObject

/**
 * @property isRedirect Whether the proposed location is the target of a server
 *  redirect. When it's false, the visit can still have started without a tap,
 *  e.g. from JavaScript. It's never read from or written to JSON.
 */
data class VisitOptions(
    @SerializedName("action") val action: VisitAction = VisitAction.ADVANCE,
    @SerializedName("snapshotHTML") val snapshotHTML: String? = null,
    @SerializedName("response") val response: VisitResponse? = null,
    @Transient val isRedirect: Boolean = false
) {
    companion object {
        fun fromJSON(json: String?): VisitOptions? = try {
            json?.toObject(object : TypeToken<VisitOptions>() {})
        } catch (e: Exception) {
            null
        }
    }
}
