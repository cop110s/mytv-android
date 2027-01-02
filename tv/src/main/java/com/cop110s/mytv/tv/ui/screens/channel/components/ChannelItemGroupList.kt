package com.cop110s.mytv.tv.ui.screens.channel.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.distinctUntilChanged
import com.cop110s.mytv.core.data.entities.channel.Channel
import com.cop110s.mytv.core.data.entities.channel.ChannelGroupList
import com.cop110s.mytv.core.data.entities.channel.ChannelGroupList.Companion.channelGroupIdx
import com.cop110s.mytv.core.data.entities.channel.ChannelGroupList.Companion.channelList
import com.cop110s.mytv.core.data.entities.epg.EpgList
import com.cop110s.mytv.core.data.entities.epg.EpgList.Companion.recentProgramme
import com.cop110s.mytv.tv.ui.rememberChildPadding
import com.cop110s.mytv.tv.ui.theme.MyTVTheme
import com.cop110s.mytv.tv.ui.utils.handleKeyEvents
import com.cop110s.mytv.tv.ui.utils.ifElse

/**
 * 有分组时的频道列表。
 *
 * 分组标题占满一整行，每个分组的频道和“全部”列表一样按固定列数换行，而不是所有频道挤在
 * 一条横向的 LazyRow 里。
 */
@Composable
fun ChannelItemGroupList(
    modifier: Modifier = Modifier,
    channelGroupListProvider: () -> ChannelGroupList = { ChannelGroupList() },
    currentChannelProvider: () -> Channel = { Channel() },
    showChannelLogoProvider: () -> Boolean = { false },
    onChannelSelected: (Channel) -> Unit = {},
    onChannelFavoriteToggle: (Channel) -> Unit = {},
    epgListProvider: () -> EpgList = { EpgList() },
    showEpgProgrammeProgressProvider: () -> Boolean = { false },
    onToFavorite: () -> Unit = {},
    onUserAction: () -> Unit = {},
) {
    val channelGroupList = channelGroupListProvider()
    val currentChannel = currentChannelProvider()
    val childPadding = rememberChildPadding()
    val gridSize = 6

    // Keep the current channel composed so it can receive the initial focus. If it is in the
    // first row of its group, start at the group header; otherwise start at the row containing it.
    val currentGroupIdx = channelGroupList.channelGroupIdx(currentChannel)
    var initialFirstVisibleItemIndex = 0
    if (currentGroupIdx >= 0) {
        var groupHeaderIndex = 0
        for (i in 0 until currentGroupIdx) {
            groupHeaderIndex += 1 + channelGroupList[i].channelList.size
        }
        val channelIndexInGroup = channelGroupList[currentGroupIdx].channelList.indexOf(currentChannel)
        initialFirstVisibleItemIndex = if (channelIndexInGroup in 0 until gridSize) {
            groupHeaderIndex
        } else {
            groupHeaderIndex + 1 + (channelIndexInGroup / gridSize) * gridSize
        }
    }

    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = initialFirstVisibleItemIndex,
    )
    var hasItemFocused by remember { mutableStateOf(false) }

    LaunchedEffect(gridState) {
        snapshotFlow { gridState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { _ -> onUserAction() }
    }

    LazyVerticalGrid(
        modifier = modifier,
        state = gridState,
        columns = GridCells.Fixed(gridSize),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(
            top = 6.dp,
            start = childPadding.start,
            end = childPadding.end,
            bottom = childPadding.bottom,
        ),
    ) {
        channelGroupList.forEachIndexed { groupIndex, channelGroup ->
            item(
                key = "channel-group-header-$groupIndex",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                Row(
                    modifier = if (groupIndex > 0) Modifier.padding(top = 10.dp) else Modifier,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(channelGroup.name, style = MaterialTheme.typography.labelMedium)
                    Text(
                        "${channelGroup.channelList.size}个频道",
                        style = MaterialTheme.typography.labelMedium,
                        color = LocalContentColor.current.copy(0.8f),
                    )
                }
            }

            itemsIndexed(
                items = channelGroup.channelList,
                key = { channelIndex, _ -> "channel-$groupIndex-$channelIndex" },
            ) { _, channel ->
                ChannelItem(
                    modifier = Modifier.ifElse(
                        groupIndex == 0,
                        Modifier.handleKeyEvents(onUp = onToFavorite),
                    ),
                    channelProvider = { channel },
                    showChannelLogoProvider = showChannelLogoProvider,
                    onChannelSelected = { onChannelSelected(channel) },
                    onChannelFavoriteToggle = { onChannelFavoriteToggle(channel) },
                    recentEpgProgrammeProvider = { epgListProvider().recentProgramme(channel) },
                    showEpgProgrammeProgressProvider = showEpgProgrammeProgressProvider,
                    initialFocusedProvider = { channel == currentChannel && !hasItemFocused },
                    onInitialFocused = { hasItemFocused = true },
                )
            }
        }
    }
}

@Preview
@Composable
private fun ChannelItemGroupListPreview() {
    MyTVTheme {
        ChannelItemGroupList(
            modifier = Modifier.padding(20.dp),
            channelGroupListProvider = { ChannelGroupList.EXAMPLE },
            currentChannelProvider = { ChannelGroupList.EXAMPLE.first().channelList.first() },
            epgListProvider = { EpgList.example(ChannelGroupList.EXAMPLE.channelList) },
            showEpgProgrammeProgressProvider = { true },
        )
    }
}
