package app.metime.android.music

import android.database.sqlite.SQLiteException
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.metime.android.R
import app.metime.android.open.Browsers
import app.metime.android.player.PlayerArtwork
import app.metime.android.shell.AppSession
import app.metime.android.theme.Tokens
import app.metime.core.music.AlbumDetail
import app.metime.core.music.AlbumTrack
import app.metime.core.music.FolderAccess
import app.metime.core.music.PictureCredit
import kotlinx.coroutines.flow.onStart

/**
 * An album's screen (feature 007 T031, FR-021, FR-022): its cover, title, artist, release date and
 * genre, then its tracks in play order. Play carries on where the album was left; a track plays from
 * its start, and the rest of the album follows. Back returns to the Library.
 */
@Composable
fun AlbumScreen(
    session: AppSession,
    itemId: String,
    onBack: () -> Unit,
) {
    val res = LocalResources.current
    var album by remember(itemId) { mutableStateOf<AlbumDetail?>(null) }
    var loaded by remember(itemId) { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    LaunchedEffect(itemId) {
        session.core.music
            .albumChanges(itemId)
            .onStart { emit(Unit) }
            .collect {
                album =
                    try {
                        session.core.music.album(itemId)
                    } catch (_: IllegalStateException) {
                        null // The library closed meanwhile (a restart or erase).
                    } catch (_: SQLiteException) {
                        null
                    }
                loaded = true
            }
    }
    val playback =
        remember(session) {
            session.albumPlayback(res)
        }
    AlbumScaffold(album, loaded, onBack) { shown, trackId -> playback?.play(shown, trackId) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlbumScaffold(
    album: AlbumDetail?,
    loaded: Boolean,
    onBack: () -> Unit,
    onPlay: (AlbumDetail, String?) -> Unit,
) {
    val res = LocalResources.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        album?.let { MusicText.albumTitle(res, it.title) }.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, Modifier.testTag("album_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        },
        modifier = Modifier.testTag("album_screen"),
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                album != null -> TrackList(album, onPlay)
                loaded ->
                    Text(
                        stringResource(R.string.album_gone),
                        Modifier.align(Alignment.Center).padding(Tokens.Spacing.l).testTag("album_gone"),
                        textAlign = TextAlign.Center,
                    )
                else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun TrackList(
    album: AlbumDetail,
    onPlay: (AlbumDetail, String?) -> Unit,
) {
    val discs =
        album.tracks
            .mapNotNull { it.discNumber }
            .toSet()
            .size > 1
    LazyColumn(Modifier.fillMaxSize().testTag("track_list")) {
        item(key = "header") { AlbumHeader(album) { onPlay(album, null) } }
        items(album.tracks, key = { it.id }) { track ->
            TrackRow(track, showDisc = discs) { onPlay(album, track.id) }
            HorizontalDivider()
        }
    }
}

@Composable
private fun AlbumHeader(
    album: AlbumDetail,
    onPlay: () -> Unit,
) {
    val res = LocalResources.current
    Column(
        Modifier.fillMaxWidth().padding(Tokens.Spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
    ) {
        PlayerArtwork(album.keptPicturePath, ALBUM_COVER, isPhoto = album.artistPhotoCredit != null)
        album.artistPhotoCredit?.let { PhotoCredit(it) }
        Text(
            MusicText.albumTitle(res, album.title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            MusicText.artist(res, album.artist, album.artistKind),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        val facts =
            listOfNotNull(
                album.releaseDate?.let { MusicText.releaseDate(it) },
                album.genre,
                res.getQuantityString(
                    R.plurals.album_tracks,
                    album.tracks.count { it.playable },
                    album.tracks.count { it.playable },
                ),
            )
        Text(
            facts.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        AlbumNotes(album)
        if (album.tracks.any { it.playable } && album.folderAccess == FolderAccess.Ok) {
            Button(onClick = onPlay, modifier = Modifier.testTag("album_play")) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Text(stringResource(if (album.resumeTrackId != null) R.string.album_resume else R.string.album_play))
            }
        }
    }
}

/** Who took the artist's photo and its licence, as the licence asks; opens its page on Wikimedia Commons. */
@Composable
private fun PhotoCredit(credit: PictureCredit) {
    val context = LocalContext.current
    val by = listOfNotNull(credit.author, credit.license).joinToString(", ")
    TextButton(
        onClick = { Browsers.open(context, credit.page.toUri()) },
        modifier = Modifier.widthIn(max = Tokens.Layout.readableWidth).testTag("album_photo_credit"),
    ) {
        Text(
            stringResource(R.string.album_photo_credit, by),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
    }
}

/** Files skipped, and a folder MeTime can't reach (FR-040, FR-044). */
@Composable
private fun AlbumNotes(album: AlbumDetail) {
    val res = LocalResources.current
    val notes =
        listOfNotNull(
            when (album.folderAccess) {
                FolderAccess.Unreachable -> res.getString(R.string.album_folder_unreachable)
                FolderAccess.Revoked -> res.getString(R.string.album_folder_revoked)
                else -> null
            },
            album.skippedUnplayable.takeIf { it > 0 }?.let {
                res.getQuantityString(R.plurals.album_skipped_unplayable, it, it)
            },
            album.skippedUnreadable.takeIf { it > 0 }?.let {
                res.getQuantityString(R.plurals.album_skipped_unreadable, it, it)
            },
        )
    notes.forEach {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = Tokens.Layout.readableWidth).testTag("album_note"),
        )
    }
}

@Composable
private fun TrackRow(
    track: AlbumTrack,
    showDisc: Boolean,
    onPlay: () -> Unit,
) {
    val res = LocalResources.current
    val title = MusicText.trackTitle(res, track)
    val number =
        track.trackNumber?.let { n -> if (showDisc && track.discNumber != null) "${track.discNumber}-$n" else "$n" }
    val length = track.durationSeconds?.let(MusicText::duration)
    val description =
        listOfNotNull(
            title,
            length,
            if (track.playable) null else res.getQuantityString(R.plurals.album_skipped_unplayable, 1, 1),
        ).joinToString(", ")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TRACK_ROW_MIN)
            .then(if (track.playable) Modifier.clickable(onClick = onPlay) else Modifier)
            .padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.s)
            .clearAndSetSemantics { contentDescription = description }
            .testTag("track_${track.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.m),
    ) {
        Text(
            number.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = TRACK_NUMBER_WIDTH),
        )
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            color =
                if (track.playable) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            modifier = Modifier.weight(1f),
        )
        length?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

private val ALBUM_COVER = 200.dp
private val TRACK_ROW_MIN = 56.dp
private val TRACK_NUMBER_WIDTH = 28.dp
