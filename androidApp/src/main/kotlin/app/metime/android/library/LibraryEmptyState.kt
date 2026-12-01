package app.metime.android.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.metime.android.R
import app.metime.android.shell.EmptyState

@Composable
fun LibraryEmptyState() =
    EmptyState(
        tag = "empty_library",
        illustration = R.drawable.illustration_library,
        headline = stringResource(R.string.empty_library_headline),
        body = stringResource(R.string.empty_library_body),
        nextStep = stringResource(R.string.empty_library_next),
        tip = stringResource(R.string.empty_library_tip),
    )
