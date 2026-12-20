package app.metime.android.library

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import app.metime.android.R
import app.metime.android.theme.Tokens
import app.metime.core.feed.LibraryFilter
import app.metime.core.feed.LibraryLengthFilter
import app.metime.core.feed.LibraryStatusFilter
import app.metime.core.feed.LibraryTypeFilter

/**
 * The Library's filters (feature 002, FR-020): Status, Type and Length above the cards, each a menu
 * that stays open while several are chosen, and Clear while any is on.
 */
@Composable
fun LibraryFilterBar(
    filter: LibraryFilter,
    onChange: (LibraryFilter) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Tokens.Spacing.m, vertical = Tokens.Spacing.xs)
            .testTag("library_filters"),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterMenu(
            name = stringResource(R.string.filter_status),
            tag = "filter_status",
            options =
                LibraryStatusFilter.entries.map { status ->
                    FilterOption(stringResource(status.label), status.name, status in filter.statuses) {
                        onChange(filter.toggling(status))
                    }
                },
        )
        FilterMenu(
            name = stringResource(R.string.filter_type),
            tag = "filter_type",
            options =
                LibraryTypeFilter.entries.map { type ->
                    FilterOption(stringResource(type.label), type.name, type in filter.types) {
                        onChange(filter.toggling(type))
                    }
                },
        )
        FilterMenu(
            name = stringResource(R.string.filter_length),
            tag = "filter_length",
            options =
                LibraryLengthFilter.entries.map { length ->
                    FilterOption(stringResource(length.label), length.name, length in filter.lengths) {
                        onChange(filter.toggling(length))
                    }
                },
        )
        if (filter.isActive) {
            TextButton(onClick = { onChange(LibraryFilter.NONE) }, modifier = Modifier.testTag("filter_clear")) {
                val description = stringResource(R.string.filter_clear_all)
                Text(
                    stringResource(R.string.filter_clear),
                    Modifier.clearAndSetSemantics { contentDescription = description },
                )
            }
        }
    }
}

private class FilterOption(
    val label: String,
    val tag: String,
    val chosen: Boolean,
    val onToggle: () -> Unit,
)

/** One group: its chip says what's chosen, and its menu ticks each choice. */
@Composable
private fun FilterMenu(
    name: String,
    tag: String,
    options: List<FilterOption>,
) {
    var open by remember { mutableStateOf(false) }
    val chosen = options.filter { it.chosen }
    val label =
        when (chosen.size) {
            0 -> name
            1 -> chosen.single().label
            else -> stringResource(R.string.filter_several, name, chosen.size)
        }
    val description = (listOf(name) + chosen.map { it.label }).joinToString()
    Box {
        FilterChip(
            selected = chosen.isNotEmpty(),
            onClick = { open = true },
            // Says the group as well as what's chosen in it: "Status, Finished".
            label = { Text(label, Modifier.clearAndSetSemantics { contentDescription = description }) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
            // Drawn 32 dp tall, touched 48 dp tall (Material's minimum touch target).
            modifier =
                Modifier
                    .minimumInteractiveComponentSize()
                    .semantics { role = Role.DropdownList }
                    .testTag(tag),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (option in options) {
                DropdownMenuItem(
                    text = { Text(option.label) },
                    trailingIcon = { if (option.chosen) Icon(Icons.Filled.Check, contentDescription = null) },
                    onClick = option.onToggle,
                    modifier =
                        Modifier.semantics {
                            role = Role.Checkbox
                            toggleableState = if (option.chosen) ToggleableState.On else ToggleableState.Off
                            testTag = "filter_option_${option.tag}"
                        },
                )
            }
        }
    }
}

/** The filters keep nothing: say so, and offer to clear them. */
@Composable
fun NoFilterMatches(onClear: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Tokens.Spacing.l)
            .testTag("library_no_matches"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Spacing.m, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.filter_no_matches),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = Tokens.Layout.readableWidth),
        )
        Button(onClick = onClear, modifier = Modifier.testTag("button_clear_filters")) {
            Text(stringResource(R.string.filter_clear_all))
        }
    }
}

private val LibraryStatusFilter.label: Int
    get() =
        when (this) {
            LibraryStatusFilter.NOT_STARTED -> R.string.filter_not_started
            LibraryStatusFilter.IN_PROGRESS -> R.string.filter_in_progress
            LibraryStatusFilter.FINISHED -> R.string.filter_finished
        }

private val LibraryTypeFilter.label: Int
    get() =
        when (this) {
            LibraryTypeFilter.VIDEO -> R.string.filter_video
            LibraryTypeFilter.AUDIO -> R.string.filter_audio
            LibraryTypeFilter.ARTICLE -> R.string.filter_article
        }

private val LibraryLengthFilter.label: Int
    get() =
        when (this) {
            LibraryLengthFilter.UNDER_10_MIN -> R.string.filter_under_10
            LibraryLengthFilter.FROM_10_TO_30_MIN -> R.string.filter_10_to_30
            LibraryLengthFilter.FROM_30_TO_60_MIN -> R.string.filter_30_to_60
            LibraryLengthFilter.FROM_60_MIN -> R.string.filter_from_60
        }
