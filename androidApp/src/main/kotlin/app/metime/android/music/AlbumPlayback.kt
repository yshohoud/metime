package app.metime.android.music

import android.content.res.Resources
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import app.metime.android.player.EpisodeFacts
import app.metime.android.player.EpisodePlayer
import app.metime.android.player.PlayerDisplay
import app.metime.android.player.TrackPlace
import app.metime.core.AppCore
import app.metime.core.listen.ListeningRules
import app.metime.core.music.AlbumDetail
import app.metime.core.music.AlbumQueue
import app.metime.core.music.AlbumTrack
import app.metime.core.music.Music
import app.metime.core.shows.MediaKind
import app.metime.core.shows.PlaybackFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * Plays an album's tracks in order through the app's one player (feature 007, research R10), from
 * the file the user picked. The core is told where each track is, so the album resumes there; an
 * album is never marked finished by listening (FR-030).
 */
class AlbumPlayback(
    private val player: EpisodePlayer,
    private val core: AppCore,
    private val scope: CoroutineScope,
    private val res: Resources,
) {
    /** Plays [album] from [trackId] (or where it was left, else its first track). */
    fun play(
        album: AlbumDetail,
        trackId: String? = null,
    ) {
        val tracks = album.tracks.filter { it.playable }
        if (tracks.isEmpty()) return
        val start =
            tracks.indexOfFirst { it.id == (trackId ?: album.resumeTrackId) }.takeIf { it >= 0 } ?: 0
        // A track picked starts at its beginning; carrying on resumes a few seconds before it stopped.
        val at =
            if (trackId == null) {
                (tracks[start].progressSeconds - ListeningRules.RESUME_BACK_SECONDS).coerceAtLeast(0)
            } else {
                0
            }
        // Only one thing plays: a playlist playing stops at its place (006 FR-048, invariant 24).
        tell { starting(album.itemId) }
        load(album, tracks, start, at)
    }

    /** Tells the core, in the order called: each runs up to the library's own thread at once. */
    private fun tell(fact: suspend Music.() -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                core.music.fact()
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Music playback not kept: ${e::class.simpleName}") // The library closed meanwhile.
            }
        }
    }

    private fun load(
        album: AlbumDetail,
        tracks: List<AlbumTrack>,
        index: Int,
        atSeconds: Long,
    ) {
        val track = tracks[index]
        val uri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(track.folderRef), track.fileRef)
        val display =
            PlayerDisplay(
                episodeId = MUSIC_TRACK_PREFIX + track.id,
                title = MusicText.trackTitle(res, track),
                showTitle = MusicText.albumTitle(res, album.title),
                artworkUrl = album.keptPicturePath,
                kind = MediaKind.AUDIO,
                // The track's own on a compilation; without any artist tag, the album's title stands in.
                artist = track.artist ?: album.artist,
                artworkIsPhoto = album.artistPhotoCredit != null,
                track = TrackPlace(hasNext = AlbumQueue.next(index, tracks.size) != null),
            )
        player.load(uri.toString(), TrackFacts(album, tracks, index), atSeconds, display)
    }

    private inner class TrackFacts(
        private val album: AlbumDetail,
        private val tracks: List<AlbumTrack>,
        private val index: Int,
    ) : EpisodeFacts {
        private val trackId = tracks[index].id
        private var savedAt = 0L

        /** Whether any of it played: a track skipped before it started keeps the place it had (FR-032). */
        private var heard = false

        private fun save(
            seconds: Long,
            ended: Boolean = false,
        ) = tell { played(trackId, seconds, ended) }

        override fun started(atSeconds: Long) {
            heard = true
            save(atSeconds)
        }

        override fun position(
            seconds: Long,
            durationSeconds: Long?,
        ) {
            if (kotlin.math.abs(seconds - savedAt) < MUSIC_SAVE_EVERY_SECONDS) return
            savedAt = seconds
            save(seconds)
        }

        override fun paused(atSeconds: Long) = save(atSeconds)

        override fun ended() = save(0, ended = true)

        override fun failed(kind: PlaybackFailure) = Unit

        override fun stopped(atSeconds: Long) {
            if (heard) save(atSeconds)
        }

        // Only the user marks an album finished (FR-030); a track has no such mark.
        override fun markFinished() = Unit

        override fun next(): Boolean {
            val next = AlbumQueue.next(index, tracks.size) ?: return false
            // "Play next automatically" off: the album stops after this track (FR-031).
            if (core.music.playsNext()) load(album, tracks, next, 0)
            return true
        }

        override fun skipToNext(): Boolean = skipTo(AlbumQueue.next(index, tracks.size))

        override fun skipToPrevious(atSeconds: Long): Boolean = skipTo(AlbumQueue.previous(index, atSeconds))

        private fun skipTo(track: Int?): Boolean {
            load(album, tracks, track ?: return false, 0)
            return true
        }
    }

    companion object {
        /** Keeps a track's player identity apart from episodes'. */
        const val MUSIC_TRACK_PREFIX = "track:"
        private const val TAG = "AlbumPlayback"
        private const val MUSIC_SAVE_EVERY_SECONDS = 10L
    }
}
