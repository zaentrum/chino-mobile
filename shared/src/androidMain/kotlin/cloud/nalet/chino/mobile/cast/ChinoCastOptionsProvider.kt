package cloud.nalet.chino.mobile.cast

import android.content.Context
import android.net.Uri
import cloud.nalet.chino.mobile.shared.R
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.LaunchOptions
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.ImageHints
import com.google.android.gms.cast.framework.media.ImagePicker
import com.google.android.gms.cast.framework.media.MediaIntentReceiver
import com.google.android.gms.cast.framework.media.NotificationOptions
import com.google.android.gms.common.images.WebImage

/**
 * The receiver the TV runs without a Cast application of the product's:
 * Google's Default Media Receiver, a player that needs no registration in the
 * Cast console. The Cast button finds the devices that run it.
 */
const val CAST_RECEIVER_APP_ID: String = CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID

/**
 * The product's Cast application the app is built with: the build value
 * `castApplicationId` (androidApp/build.gradle.kts), carried in as the string
 * resource `chino_cast_application_id`; empty by default - no application is
 * registered - and then the phone casts to [CAST_RECEIVER_APP_ID] as before.
 */
fun castApplicationId(context: Context): String =
    runCatching { context.getString(R.string.chino_cast_application_id) }.getOrDefault("").trim()

/** The receiver the phone asks the TV for, and whether it says it can talk
 *  to an Android TV app. */
data class CastReceiver(val applicationId: String, val androidReceiverCompatible: Boolean)

/**
 * The receiver for [castApplicationId]: the product's Cast application, with
 * Google's launch option that says the sender can talk to an Android TV app
 * ("Android receiver compatible"): a TV with the app starts it, every other
 * device loads the application's receiver page (the specification, chino,
 * section 14.6). Empty: Google's default receiver, as before.
 */
fun castReceiverFor(castApplicationId: String): CastReceiver =
    if (castRequestsOn(castApplicationId)) {
        CastReceiver(castApplicationId.trim(), androidReceiverCompatible = true)
    } else {
        CastReceiver(CAST_RECEIVER_APP_ID, androidReceiverCompatible = false)
    }

/**
 * The Cast framework's options, named in the manifest
 * (OPTIONS_PROVIDER_CLASS_NAME): the receiver; the full controls
 * ([CastExpandedControlsActivity]) the bar and the notification open; the
 * notification's and lock screen's play or pause and stop; the artwork each
 * place shows. A session the app was in when it was closed is resumed, and
 * ending one - stop casting - stops the receiver on the TV as well.
 */
class ChinoCastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions = castOptions(castReceiverFor(castApplicationId(context)))

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/** The framework's options for [receiver]. */
internal fun castOptions(receiver: CastReceiver): CastOptions {
    val notification = NotificationOptions.Builder()
        .setActions(
            listOf(MediaIntentReceiver.ACTION_TOGGLE_PLAYBACK, MediaIntentReceiver.ACTION_STOP_CASTING),
            intArrayOf(0, 1),
        )
        .setTargetActivityClassName(CastExpandedControlsActivity::class.java.name)
        .build()
    val media = CastMediaOptions.Builder()
        .setNotificationOptions(notification)
        .setExpandedControllerActivityClassName(CastExpandedControlsActivity::class.java.name)
        .setImagePicker(CastArtworkPicker())
        .setMediaSessionEnabled(true)
        .build()
    return CastOptions.Builder()
        .setReceiverApplicationId(receiver.applicationId)
        .apply {
            if (receiver.androidReceiverCompatible) {
                setLaunchOptions(LaunchOptions.Builder().setAndroidReceiverCompatible(true).build())
            }
        }
        .setCastMediaOptions(media)
        .setStopReceiverApplicationWhenEndingSession(true)
        .setResumeSavedSession(true)
        .setEnableReconnectionService(true)
        .build()
}

/** The bar's thumbnail is the poster, the full controls, the notification
 *  and the lock screen the backdrop ([pickCastImage]). */
internal class CastArtworkPicker : ImagePicker() {
    override fun onPickImage(mediaMetadata: MediaMetadata?, hints: ImageHints): WebImage? {
        val images = mediaMetadata?.images.orEmpty()
        val use = if (hints.type == IMAGE_TYPE_MINI_CONTROLLER_THUMBNAIL) CastArtworkUse.Thumbnail else CastArtworkUse.Background
        val shapes = images.map { CastImage(it.url.toString(), it.width, it.height, castImageShape(it.width, it.height)) }
        val picked = pickCastImage(shapes, use)?.let { images[it] } ?: return null
        // The request's artwork is at its bare address: signed for the
        // phone's own widgets here, on the phone, never in what the TV got.
        val signed = ChinoCast.artworkForThePhone(picked.url.toString()) ?: return picked
        return WebImage(Uri.parse(signed), picked.width, picked.height)
    }
}
