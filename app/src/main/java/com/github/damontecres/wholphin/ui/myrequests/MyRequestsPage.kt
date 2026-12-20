package com.github.damontecres.wholphin.ui.myrequests

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.MyRequestItem
import com.github.damontecres.wholphin.data.model.MyRequestState
import com.github.damontecres.wholphin.data.model.MyRequestsFilter
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.ui.FontAwesome
import com.github.damontecres.wholphin.ui.cards.DiscoverItemCard
import com.github.damontecres.wholphin.ui.components.LoadingPage
import com.github.damontecres.wholphin.ui.components.TabDetails
import com.github.damontecres.wholphin.ui.components.TabbedPage
import com.github.damontecres.wholphin.ui.components.TextButton
import com.github.damontecres.wholphin.ui.components.TvDropdownMenuItem
import com.github.damontecres.wholphin.ui.detail.CardGrid
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.tryRequestFocus

/**
 * The current user's own Seerr requests, with one tab for movies and one for TV shows
 */
@Composable
fun MyRequestsPage(modifier: Modifier = Modifier) {
    val tabs =
        remember {
            listOf(
                TabDetails(R.string.my_requests_movies),
                TabDetails(R.string.my_requests_series),
            )
        }
    var showHeader by rememberSaveable { mutableStateOf(true) }
    TabbedPage(
        itemId = NavDrawerItem.MyRequests.id,
        tabs = tabs,
        modifier = modifier,
        showTabs = showHeader,
    ) { tabIndex, tabDetails ->
        val type = if (tabIndex == 0) SeerrItemType.MOVIE else SeerrItemType.TV
        MyRequestsTab(
            type = type,
            focusRequesterOnEmpty = tabDetails.tabFocusRequester,
            positionCallback = { columns, index -> showHeader = index < columns },
            modifier =
                Modifier
                    .fillMaxSize()
                    .focusRequester(tabDetails.contentFocusRequester),
        )
    }
}

@Composable
private fun MyRequestsTab(
    type: SeerrItemType,
    focusRequesterOnEmpty: FocusRequester,
    positionCallback: (columns: Int, position: Int) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MyRequestsViewModel =
        hiltViewModel<MyRequestsViewModel, MyRequestsViewModel.Factory>(
            key = "my_requests_${type.name}",
            creationCallback = { it.create(type) },
        ),
) {
    val state by viewModel.state.collectAsState()
    val filter by viewModel.filter.collectAsState()
    val filterFocusRequester = remember { FocusRequester() }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier,
    ) {
        if (state !is MyRequestsUiState.NotConfigured) {
            MyRequestsFilterButton(
                current = filter,
                onChange = viewModel::setFilter,
                modifier = Modifier.focusRequester(filterFocusRequester),
            )
        }
        when (val st = state) {
            MyRequestsUiState.Loading -> {
                LoadingPage(Modifier.focusable())
            }

            MyRequestsUiState.NotConfigured -> {
                LaunchedEffect(Unit) { focusRequesterOnEmpty.tryRequestFocus() }
                CenteredMessage(stringResource(R.string.my_requests_not_configured))
            }

            is MyRequestsUiState.Error -> {
                LaunchedEffect(Unit) { filterFocusRequester.tryRequestFocus() }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                ) {
                    CenteredMessage(stringResource(R.string.my_requests_connection_error), fill = false)
                    st.exception?.localizedMessage?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        stringRes = R.string.my_requests_retry,
                        onClick = viewModel::refresh,
                    )
                }
            }

            is MyRequestsUiState.Success -> {
                val requests = st.requests
                val gridFocusRequester = remember { FocusRequester() }
                LaunchedEffect(requests) {
                    if (requests.isNotEmpty()) {
                        gridFocusRequester.tryRequestFocus()
                    } else {
                        filterFocusRequester.tryRequestFocus()
                    }
                }
                if (requests.isEmpty()) {
                    CenteredMessage(stringResource(R.string.my_requests_empty))
                } else {
                    CardGrid(
                        pager = requests,
                        onClickItem = { _, item -> viewModel.onClick(item) },
                        onLongClickItem = { _, item -> viewModel.onClick(item) },
                        onClickPlay = { _, item -> viewModel.onClickPlay(item) },
                        letterPosition = { 0 },
                        gridFocusRequester = gridFocusRequester,
                        showJumpButtons = false,
                        showLetterButtons = false,
                        spacing = 16.dp,
                        cardContent = { (item, _, onClick, onLongClick, _, mod) ->
                            MyRequestCard(
                                item = item,
                                onClick = onClick,
                                onLongClick = onLongClick,
                                modifier = mod,
                            )
                        },
                        columns = 6,
                        positionCallback = positionCallback,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun MyRequestCard(
    item: MyRequestItem?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier,
    ) {
        DiscoverItemCard(
            item = item?.item,
            onClick = onClick,
            onLongClick = onLongClick,
            showOverlay = false,
        )
        if (item != null && item.state != MyRequestState.AVAILABLE) {
            StateBadge(item.state)
        }
    }
}

@Composable
private fun StateBadge(
    state: MyRequestState,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val (background, content) =
        when (state) {
            MyRequestState.AVAILABLE,
            MyRequestState.PARTIALLY_AVAILABLE,
            -> colors.primaryContainer to colors.onPrimaryContainer

            MyRequestState.DECLINED,
            MyRequestState.FAILED,
            MyRequestState.NOT_IN_LIBRARY,
            MyRequestState.DELETED,
            -> colors.errorContainer to colors.onErrorContainer

            MyRequestState.PENDING_APPROVAL,
            MyRequestState.PROCESSING,
            MyRequestState.UNKNOWN,
            -> colors.secondaryContainer to colors.onSecondaryContainer
        }
    Text(
        text = stringResource(state.labelRes),
        style = MaterialTheme.typography.labelSmall,
        color = content,
        maxLines = 1,
        modifier =
            modifier
                .background(background, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun MyRequestsFilterButton(
    current: MyRequestsFilter,
    onChange: (MyRequestsFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(modifier = modifier.padding(start = 16.dp)) {
        Box {
            TextButton(onClick = { expanded = true }) {
                Text(
                    text = stringResource(R.string.fa_filter),
                    fontFamily = FontAwesome,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Text(text = stringResource(current.labelRes))
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                MyRequestsFilter.entries.forEach { option ->
                    TvDropdownMenuItem(
                        leadingIcon = {
                            if (option == current) {
                                Text(
                                    text = stringResource(R.string.fa_check),
                                    fontFamily = FontAwesome,
                                )
                            }
                        },
                        text = { Text(text = stringResource(option.labelRes)) },
                        onClick = {
                            expanded = false
                            onChange.invoke(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CenteredMessage(
    text: String,
    modifier: Modifier = Modifier,
    fill: Boolean = true,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
        modifier =
            if (fill) {
                modifier.fillMaxSize().padding(top = 48.dp)
            } else {
                modifier
            },
    )
}
