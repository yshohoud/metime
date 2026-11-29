package app.metime.android.insights

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.metime.android.R
import app.metime.android.shell.EmptyState

@Composable
fun InsightsEmptyState() =
    EmptyState(
        tag = "empty_insights",
        illustration = R.drawable.illustration_insights,
        headline = stringResource(R.string.empty_insights_headline),
        body = stringResource(R.string.empty_insights_body),
        nextStep = stringResource(R.string.empty_insights_next),
    )
