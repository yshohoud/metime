package app.metime.android.player

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.metime.android.R
import app.metime.android.lookup.OkHttpDetailsFetcher
import app.metime.core.AppCore
import app.metime.core.listen.ListeningSession
import app.metime.core.listen.PlayPlan
import app.metime.core.platform.CredentialStore
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.shows.MediaKind
import app.metime.core.shows.NotPlayableReason
import app.metime.core.shows.PlaybackFailure
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ConnectException
import java.net.UnknownHostException

/** What the player tells the core about one episode (the core's `ListeningSession`); tests record them. */
interface EpisodeFacts {
    fun started(atSeconds: Long)

    fun position(
        seconds: Long,
        durationSeconds: Long?,
    )

    fun paused(atSeconds: Long)

    fun ended()

    fun failed(kind: PlaybackFailure)

    fun stopped(atSeconds: Long)

    fun markFinished()

    /** Feature 007: plays what follows itself (an album's next track); true when it did. */
    fun next(): Boolean = false

    /** Feature 007: the user's Next, whatever "Play next automatically" says; true when a track followed. */
    fun skipToNext(): Boolean = false

    /** Feature 007: the user's Previous; false when the same track should start again instead. */
    fun skipToPrevious(atSeconds: Long): Boolean = false
}

/** A music track playing in its album: the player offers Next and Previous (feature 007, FR-030). */
data class TrackPlace(
    val hasNext: Boolean,
)

private class SessionFacts(
    val session: ListeningSession,
) : EpisodeFacts {
    override fun started(atSeconds: Long) = session.started(atSeconds)

    override fun position(
        seconds: Long,
        durationSeconds: Long?,
    ) = session.position(seconds, durationSeconds)

    override fun paused(atSeconds: Long) = session.paused(atSeconds)

    override fun ended() = session.ended()

    override fun failed(kind: PlaybackFailure) = session.failed(kind)

    override fun stopped(atSeconds: Long) = session.stopped(atSeconds)

    override fun markFinished() = session.markFinished()
}

/** What the player screens show about the episode loaded. */
data class PlayerDisplay(
    val episodeId: String,
    val title: String,
    val showTitle: String,
    val artworkUrl: String?,
    val kind: MediaKind,
    /** A music track's artist, for the lock screen; [showTitle] is then its album. Null for an episode. */
    val artist: String? = null,
    /** The artwork is the artist's photo: a tall one is cropped from its top, where the face is. */
    val artworkIsPhoto: Boolean = false,
    /** Null for an episode. */
    val track: TrackPlace? = null,
)

/**
 * MeTime's own player for episodes on Android (feature 005 T085, research R8, R9): one ExoPlayer for
 * the app, which [PlaybackService] puts in a media session for the notification, the lock screen and
 * playing in the background. It reports facts to the episode's `ListeningSession`; the core decides
 * what they mean (progress, finished, time spent).
 *
 * Two kinds of "playing", as on iOS: [isPlaying] is what the user asked for (play when ready); the
 * facts follow what ExoPlayer actually does, so a long stall isn't counted as listening. Audio focus
 * (calls, other apps) and headphones coming out are ExoPlayer's own handling (scenario 1.11).
 *
 * Everything here runs on the main thread.
 */
@OptIn(UnstableApi::class)
@Suppress("TooManyFunctions") // The contract's controls and the facts they drive, in one owner (as ListeningSession).
class EpisodePlayer(
    private val context: Context,
    private val credentials: () -> CredentialStore,
    private val allowLocalAddresses: Boolean,
    /** The current session's picture loader (invariant 20), for the lock screen's artwork. */
    private val pictures: () -> ImageLoader? = { null },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val player: ExoPlayer by lazy {
        ExoPlayer
            .Builder(context)
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                // Calls and other apps take the audio; it comes back after a short interruption.
                true,
            ).setHandleAudioBecomingNoisy(true) // Headphones out: pause.
            // The lock screen's and notification's skips, as the player's own buttons.
            .setSeekBackIncrementMs(PLAYER_SKIP_BACK_SECONDS * MILLIS)
            .setSeekForwardIncrementMs(PLAYER_SKIP_FORWARD_SECONDS * MILLIS)
            // Only for a source Media3 builds itself (a replaced item it can't update in place):
            // still the app's own client, never ExoPlayer's default one (invariant 23).
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(OkHttpDataSource.Factory(MediaHttp.client(null, allowLocalAddresses))),
            ).setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .also { it.addListener(listener) }
    }

    private val display = MutableStateFlow<PlayerDisplay?>(null)
    private val playing = MutableStateFlow(false)
    private val positionSeconds = MutableStateFlow(0.0)
    private val durationSeconds = MutableStateFlow<Double?>(null)
    private val speed = MutableStateFlow(1f)
    private val note = MutableStateFlow<String?>(null)
    private val video = MutableStateFlow(false)

    /** The episode loaded, playing or paused. */
    val current: StateFlow<PlayerDisplay?> = display.asStateFlow()

    /** The user wants it playing (the Play/Pause buttons show this). */
    val isPlaying: StateFlow<Boolean> = playing.asStateFlow()
    val position: StateFlow<Double> = positionSeconds.asStateFlow()
    val duration: StateFlow<Double?> = durationSeconds.asStateFlow()
    val rate: StateFlow<Float> = speed.asStateFlow()

    /** Something to tell the user: an episode that can't play, a failed stream. */
    val message: StateFlow<String?> = note.asStateFlow()

    /** A video episode shows full screen (scenario 1.10). */
    val showsVideo: StateFlow<Boolean> = video.asStateFlow()

    private var facts: EpisodeFacts? = null

    /** Whether the session was last told it's playing. */
    private var reportedPlaying = false
    private var ticker: Job? = null
    private var stall: Job? = null
    private var controller: ListenableFuture<MediaController>? = null
    private var artwork: Job? = null

    init {
        // MeTime leaving the screen, not an activity stopping (a rotation does that): video pauses
        // as the user's own pause, and audio goes on (research R9, T099 review).
        scope.launch {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                object : DefaultLifecycleObserver {
                    override fun onStop(owner: LifecycleOwner) {
                        if (isVideo()) pause()
                    }
                },
            )
        }
    }

    private fun isVideo(): Boolean = display.value?.kind == MediaKind.VIDEO

    private fun onScreen(): Boolean =
        ProcessLifecycleOwner
            .get()
            .lifecycle.currentState
            .isAtLeast(Lifecycle.State.STARTED)

    fun dismissMessage() {
        note.value = null
    }

    fun showVideo(shown: Boolean) {
        video.value = shown && display.value?.kind == MediaKind.VIDEO
    }

    /** Plays [episodeId] from its saved place; another episode playing stops first (FR-044). */
    fun play(
        episodeId: String,
        core: AppCore,
    ) {
        stopCurrent()
        // Only the last tap plays: an earlier one still starting stops here (US6 review).
        starting?.cancel()
        playingCore = core
        starting =
            scope.launch {
                val plan =
                    try {
                        core.listening.play(episodeId)
                    } catch (e: CancellationException) {
                        throw e // Not a library error: the caller went.
                    } catch (e: IllegalStateException) {
                        // The library closed meanwhile (a restart or an erase).
                        Log.w(TAG, "Play failed: ${e::class.simpleName}")
                        note.value = context.getString(R.string.player_failed_play)
                        return@launch
                    }
                when (plan) {
                    is PlayPlan.NotPlayable -> {
                        if (onFailed?.invoke(episodeId) != true) note.value = text(plan.reason)
                    }
                    is PlayPlan.Stream -> {
                        // The sealed file and the Keystore are read off the main thread.
                        val signIn = withContext(Dispatchers.IO) { signIn(plan) }
                        ensureActive()
                        start(plan, signIn)
                    }
                }
            }
    }

    private var starting: Job? = null

    /**
     * Feature 006: told the episode that reached its end, so a playlist moves on (FR-042); true when
     * it was the playlist's. Otherwise the show's next newer episode follows, when the core says so.
     */
    var onEnded: ((episodeId: String) -> Boolean)? = null

    /** The core the episode playing was started from, to ask what follows it. */
    private var playingCore: AppCore? = null

    /** Asking the core what follows an episode that ended. */
    private var following: Job? = null

    /**
     * Feature 006: told the episode that couldn't play, so a playlist passes over it (FR-046); true
     * when the playlist took it, and says so itself instead of the player's message.
     */
    var onFailed: ((episodeId: String) -> Boolean)? = null

    /** Where the episode playing is, in seconds; 0 with none (Previous's "first 5 seconds", FR-043). */
    fun positionSeconds(): Long = if (display.value == null) 0 else currentSeconds()

    /** Plays the episode playing from its start (Previous after its first 5 seconds, FR-043). */
    fun restart() {
        if (display.value != null) player.seekTo(0)
    }

    private fun start(
        stream: PlayPlan.Stream,
        signIn: FeedHostAuthenticator?,
    ) {
        val uri = Uri.parse(stream.mediaUrl)
        if (uri.scheme == null) {
            note.value = context.getString(R.string.player_cant_play_file)
            return
        }
        val display =
            PlayerDisplay(stream.session.episodeId, stream.title, stream.showTitle, stream.artworkUrl, stream.kind)
        load(stream.mediaUrl, SessionFacts(stream.session), stream.startAtSeconds, display, signIn)
    }

    /** The show's credentials for its feed host, when it has any (R5, R9); never for another host. */
    private fun signIn(stream: PlayPlan.Stream): FeedHostAuthenticator? {
        val host = stream.signInHost ?: return null
        val stored =
            try {
                credentials().get(stream.showId)
            } catch (e: CredentialStoreUnavailable) {
                Log.w(TAG, "Credentials unavailable: ${e::class.simpleName}")
                null
            } ?: return null
        return FeedHostAuthenticator(host, stored.credentials, allowLocalAddresses)
    }

    /** Loads and plays [url], reporting to [facts]. Tests call it directly, with recorded facts. */
    fun load(
        url: String,
        facts: EpisodeFacts,
        startAtSeconds: Long,
        display: PlayerDisplay,
        signIn: FeedHostAuthenticator? = null,
    ) {
        stopCurrent()
        this.facts = facts
        this.display.value = display
        positionSeconds.value = startAtSeconds.toDouble()
        durationSeconds.value = null
        // Feature 007: a music file the user picked is read through its content provider; anything
        // else only ever through the app's own HTTP client (invariant 23).
        val data =
            if (url.startsWith(CONTENT_SCHEME)) {
                DefaultDataSource.Factory(context)
            } else {
                OkHttpDataSource.Factory(MediaHttp.client(signIn, allowLocalAddresses))
            }
        val source = DefaultMediaSourceFactory(data).createMediaSource(mediaItem(url, display, picture = null))
        player.setMediaSource(source, startAtSeconds * MILLIS)
        player.playbackParameters = player.playbackParameters.withSpeed(speed.value)
        player.prepare()
        player.playWhenReady = true
        // A video loaded off screen is held paused at once (research R9): the button says so.
        playing.value = player.playWhenReady
        video.value = display.kind == MediaKind.VIDEO
        connectSession()
        startTicking()
        loadArtwork(url, display)
    }

    /**
     * The episode's artwork for the lock screen and notification, through the app's own picture
     * loader (invariant 20), handed to Media3 as a picture once it's here: the episode isn't held up.
     */
    private fun loadArtwork(
        url: String,
        display: PlayerDisplay,
    ) {
        val address = display.artworkUrl ?: return
        val loader = pictures() ?: return
        artwork =
            scope.launch {
                val picture = artworkPicture(loader, address, display.artworkIsPhoto) ?: return@launch
                if (this@EpisodePlayer.display.value != display || player.mediaItemCount == 0) return@launch
                // The same address, cache key and clipping: ExoPlayer updates the item in place, still
                // playing, with the source built in load (and its sign-in). Changing any of those in
                // mediaItem() would make it rebuild the source without the show's sign-in.
                player.replaceMediaItem(0, mediaItem(url, display, picture))
            }
    }

    private suspend fun artworkPicture(
        loader: ImageLoader,
        address: String,
        isPhoto: Boolean,
    ): ByteArray? {
        // A kept picture is a file path; anything else is a web address the loader checks.
        val model: Any = if (address.startsWith("/")) File(address) else address
        val request =
            ImageRequest
                .Builder(context)
                .data(model)
                .size(PLAYER_ARTWORK_PX)
                .allowHardware(false) // Compressed below, which a hardware bitmap can't be.
                .build()
        val result = loader.execute(request) as? SuccessResult ?: return null
        return withContext(Dispatchers.Default) {
            ByteArrayOutputStream()
                .also {
                    val whole = result.image.toBitmap()
                    // The lock screen crops around the middle: a tall photo is handed over square.
                    val tall = isPhoto && whole.height > whole.width
                    val picture = if (tall) Bitmap.createBitmap(whole, 0, 0, whole.width, whole.width) else whole
                    picture.compress(Bitmap.CompressFormat.JPEG, PLAYER_ARTWORK_QUALITY, it)
                }.toByteArray()
        }
    }

    private fun mediaItem(
        url: String,
        display: PlayerDisplay,
        picture: ByteArray?,
    ): MediaItem =
        MediaItem
            .Builder()
            .setUri(url)
            .setMediaId(display.episodeId)
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(display.title)
                    // The lock screen shows the artist line: the show for an episode, the artist for music.
                    .setArtist(display.artist ?: display.showTitle)
                    .setAlbumTitle(display.showTitle.takeIf { display.artist != null })
                    // The picture itself, never its address: Media3 would fetch that itself, outside
                    // the picture rules (its own user agent, no size cap or public-host check; invariant 20).
                    .setArtworkData(picture, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    .build(),
            ).build()

    /** The media session's service, for the notification and playing in the background. */
    private fun connectSession() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        controller = MediaController.Builder(context, token).buildAsync()
    }

    private fun releaseSession() {
        controller?.let(MediaController::releaseFuture)
        controller = null
    }

    val isLoaded: Boolean get() = facts != null

    fun isLoaded(episodeId: String): Boolean = display.value?.episodeId == episodeId

    fun togglePlay() {
        if (!isLoaded) return
        if (playing.value) pause() else resume()
    }

    fun pause() {
        if (!isLoaded) return
        playing.value = false
        player.playWhenReady = false
    }

    fun resume() {
        if (!isLoaded) return
        playing.value = true
        player.playWhenReady = true
    }

    fun seek(toSeconds: Double) {
        if (!isLoaded) return
        val target = toSeconds.coerceIn(0.0, durationSeconds.value ?: toSeconds.coerceAtLeast(0.0))
        positionSeconds.value = target
        player.seekTo((target * MILLIS).toLong())
    }

    /** From where the player is now: a skip from the lock screen may not have reached [position] yet. */
    fun skip(bySeconds: Double) = seek(player.currentPosition.coerceAtLeast(0) / MILLIS.toDouble() + bySeconds)

    /** The album's next track (FR-030); nothing after the last. */
    fun nextTrack() {
        facts?.skipToNext()
    }

    /** The album's track before, or this one from its start (FR-030). */
    fun previousTrack() {
        if (facts?.skipToPrevious(currentSeconds()) == false) seek(0.0)
    }

    fun setRate(newRate: Float) {
        speed.value = newRate
        player.playbackParameters = player.playbackParameters.withSpeed(newRate)
    }

    /** The user closed the player: the place is saved; near the end it counts as finished. */
    fun stop() {
        stopCurrent()
        releaseSession()
        following?.cancel()
        following = null
        // The session may be closing (a restart or an erase): its core isn't asked again.
        playingCore = null
    }

    /** "Mark as finished" in the player or on the playing episode's row (FR-032). */
    fun markFinished() {
        facts?.markFinished()
        unload()
        releaseSession()
    }

    private fun stopCurrent() {
        val facts = facts ?: return
        facts.stopped(currentSeconds())
        unload()
    }

    private fun unload() {
        facts = null
        display.value = null
        playing.value = false
        video.value = false
        reportedPlaying = false
        artwork?.cancel()
        artwork = null
        ticker?.cancel()
        ticker = null
        stall?.cancel()
        stall = null
        player.stop()
        player.clearMediaItems()
    }

    private fun currentSeconds(): Long = player.currentPosition.coerceAtLeast(0) / MILLIS

    /** About once a second: the place for the screens and the session (contract `position`). */
    private fun startTicking() {
        ticker?.cancel()
        ticker =
            scope.launch {
                while (isActive) {
                    delay(TICK_MILLIS)
                    tick()
                }
            }
    }

    private fun tick() {
        val facts = facts ?: return
        if (player.playbackState == Player.STATE_IDLE) return
        positionSeconds.value = player.currentPosition.coerceAtLeast(0) / MILLIS.toDouble()
        player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { durationSeconds.value = it / MILLIS.toDouble() }
        if (reportedPlaying) facts.position(currentSeconds(), durationSeconds.value?.toLong())
    }

    private val listener =
        object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (facts == null) return
                if (isPlaying) {
                    stall?.cancel()
                    stall = null
                    report(playing = true)
                } else if (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING) {
                    // Buffering: still playing for the user; after a while, not for listening time.
                    if (reportedPlaying && stall == null) {
                        stall =
                            scope.launch {
                                delay(STALL_MILLIS)
                                report(playing = false)
                            }
                    }
                } else {
                    stall?.cancel()
                    stall = null
                    report(playing = false)
                }
            }

            override fun onPlayWhenReadyChanged(
                playWhenReady: Boolean,
                reason: Int,
            ) {
                // Video plays only while MeTime is on screen (research R9): the notification, a
                // headset or a car can't start it in the background (T099 review).
                if (playWhenReady && isVideo() && !onScreen()) {
                    player.playWhenReady = false
                    return
                }
                // The notification, headphones or a call changed it: the buttons follow.
                if (facts != null) playing.value = playWhenReady
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && facts != null) ended()
            }

            override fun onPlayerError(error: PlaybackException) = failed(error)
        }

    private fun report(playing: Boolean) {
        val facts = facts ?: return
        if (playing == reportedPlaying) return
        reportedPlaying = playing
        if (playing) facts.started(currentSeconds()) else facts.paused(currentSeconds())
    }

    private fun ended() {
        val episodeId = display.value?.episodeId
        val endedFacts = facts
        facts?.ended()
        unload()
        releaseSession()
        if (endedFacts?.next() == true) return
        if (episodeId == null || onEnded?.invoke(episodeId) == true) return
        playNextAfter(episodeId)
    }

    /** Play next automatically, outside a playlist: the show's next newer episode, as the core decides. */
    private fun playNextAfter(episodeId: String) {
        val core = playingCore ?: return
        following =
            scope.launch {
                val next =
                    try {
                        core.listening.nextAfter(episodeId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IllegalStateException) {
                        // The library closed meanwhile (a restart or an erase): nothing follows.
                        Log.w(TAG, "Next episode failed: ${e::class.simpleName}")
                        null
                    }
                // Something else started meanwhile: that plays instead.
                if (next == null || display.value != null || starting?.isActive == true) return@launch
                // A video never starts in the background (research R9): it waits for the user.
                if (next.kind == MediaKind.VIDEO && !onScreen()) return@launch
                play(next.episodeId, core)
            }
    }

    private fun failed(error: PlaybackException) {
        val facts = facts ?: return
        val offline = isOffline(error)
        val episodeId = display.value?.episodeId
        Log.w(TAG, "Playback failed: ${error.errorCodeName}")
        report(playing = false)
        facts.failed(if (offline) PlaybackFailure.NETWORK else PlaybackFailure.UNSUPPORTED)
        unload()
        releaseSession()
        if (episodeId != null && onFailed?.invoke(episodeId) == true) return
        note.value = context.getString(if (offline) R.string.player_offline else R.string.player_failed)
    }

    private fun text(reason: NotPlayableReason): String =
        context.getString(
            when (reason) {
                NotPlayableReason.NO_FILE -> R.string.player_no_file
                NotPlayableReason.UNSUPPORTED -> R.string.player_unsupported
                NotPlayableReason.NOT_FOUND -> R.string.player_not_found
                NotPlayableReason.STORAGE -> R.string.player_failed_play
            },
        )

    companion object {
        val rates = listOf(0.8f, 1.0f, 1.2f, 1.5f, 1.75f, 2.0f)

        private const val CONTENT_SCHEME = "content:"

        /** Back and forward, in the player and on the lock screen and notification. */
        const val PLAYER_SKIP_BACK_SECONDS = 15L
        const val PLAYER_SKIP_FORWARD_SECONDS = 30L

        /** The lock screen's artwork: big enough for its largest card, small enough to pass to the system. */
        private const val PLAYER_ARTWORK_PX = 512
        private const val PLAYER_ARTWORK_QUALITY = 90
        private const val MILLIS = 1_000L
        private const val TICK_MILLIS = 1_000L

        /** Waiting for data this long counts as a pause: no listening time while stalled (FR-045). */
        private const val STALL_MILLIS = 10_000L
        private const val TAG = "MeTime"

        /** Offline: no route to the host, or none to any. */
        internal fun isOffline(error: PlaybackException): Boolean {
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) {
                var cause: Throwable? = error.cause
                while (cause != null) {
                    // A refused private address isn't being offline.
                    if (cause is OkHttpDetailsFetcher.BlockedAddress) return false
                    if (cause is UnknownHostException || cause is ConnectException) return true
                    cause = cause.cause
                }
            }
            return false
        }
    }
}
