package dev.nanovoice

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nanovoice.agent.AgentImage
import dev.nanovoice.ui.Icons
import dev.nanovoice.ui.LinkPreviewCard
import dev.nanovoice.ui.MessageText
import dev.nanovoice.ui.TypingBubble
import dev.nanovoice.ui.WorkingStatus
import dev.nanovoice.ui.firstUrl
import dev.nanovoice.ui.plainText
import dev.nanovoice.ui.copyText
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.stateDescription

/**
 * The opening of a conversation the server started over: the headline ("Rieccoci.") as large as the empty chat's, and
 * the day under it, coming in softly.
 */
@Composable
private fun OpeningHeader(text: String, day: LocalDate) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(durationMillis = 320, easing = FastOutSlowInEasing)) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 28.dp, bottom = 18.dp)
            .graphicsLayer {
                alpha = shown.value
                translationY = (1f - shown.value) * 16.dp.toPx()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        Text(
            day.format(DAY),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The conversation from before the server started over, folded: a tap shows it again, to read. A thin line across with
 * the words in the middle, as messaging apps mark where the unread messages start: part of the timeline, not a message.
 */
@Composable
private fun EarlierToggle(shown: Boolean, onToggle: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val line = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(Modifier.weight(1f), color = line)
        val state = stringResource(if (shown) R.string.state_open else R.string.state_closed)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = state }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Down to unfold, as a list that opens; up to fold the messages away again.
            Icons.Chevron(color, Modifier.rotate(if (shown) -90f else 90f), size = 18.dp)
            Text(
                stringResource(if (shown) R.string.earlier_hide else R.string.earlier_show),
                style = MaterialTheme.typography.bodyMedium,
                color = color,
            )
        }
        HorizontalDivider(Modifier.weight(1f), color = line)
    }
}

/** In the chat, where an alert came: its title and time, a tap opens it (the text itself is in "Avvisi"). */
@Composable
private fun AlertLine(title: String, time: Long, onOpen: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val at = remember(time) { Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(TIME) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icons.Bell(MaterialTheme.colorScheme.primary, size = 18.dp)
        Text(
            stringResource(R.string.alerts_line, title),
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(at, style = MaterialTheme.typography.labelSmall, color = color.copy(alpha = 0.7f))
    }
}

/**
 * Under the latest reply: "Ascolta", or "Riprova" when it is no answer (with "Controlla il collegamento" when the server
 * is not reached). The long press stays a shortcut.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplyActions(onListen: (() -> Unit)?, onRetry: (() -> Unit)?, onCheck: (() -> Unit)?) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(modifier = Modifier.closeUnder(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (onListen != null) MessageAction(onListen) {
            Icons.Speaker(color, size = 16.dp)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.reply_listen), style = MaterialTheme.typography.labelMedium, color = color)
        }
        if (onRetry != null) MessageAction(onRetry) { Text(stringResource(R.string.msg_retry), style = MaterialTheme.typography.labelMedium, color = color) }
        if (onCheck != null) MessageAction(onCheck) { Text(stringResource(R.string.status_check), style = MaterialTheme.typography.labelMedium, color = color) }
    }
}

/** A small action of the message above it ("Ascolta", "Correggi"): secondary, as the time in the bubble is. */
@Composable
private fun MessageAction(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), content = content)
}

/**
 * Drawn right under the message it belongs to: a button keeps its full touch area, but the empty top of that area
 * overlaps the gap under the bubble instead of pushing the button away from it.
 */
private fun Modifier.closeUnder(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val pull = 8.dp.roundToPx()
    layout(placeable.width, (placeable.height - pull).coerceAtLeast(0)) { placeable.place(0, -pull) }
}

/** Under the person's latest request, on their side: "Correggi", for words misheard or mistyped. */
@Composable
private fun EditAction(onEdit: () -> Unit) {
    Box(Modifier.fillMaxWidth().closeUnder(), contentAlignment = Alignment.CenterEnd) {
        MessageAction(onEdit) {
            Text(stringResource(R.string.msg_edit), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What the long-press menu of a message can ask of the chat. */
class MessageActions(
    val reply: (ChatMessage) -> Unit,
    val retry: (ChatMessage) -> Unit,
    val readAloud: (ChatMessage) -> Unit,
    val edit: (ChatMessage) -> Unit,
    /** Opens the photo picker: a photo the app no longer keeps, to attach again. */
    val attachAgain: () -> Unit = {},
    /** Opens an alert from its line "Nuovo avviso". */
    val openAlert: (Long) -> Unit = {},
)

/**
 * The conversation, laid out like a messaging app: consecutive messages of one side grouped, a date chip when the day
 * changes, the time in each bubble, a long-press menu, and a button back to the latest message when scrolled up.
 */
@Composable
fun ChatList(
    messages: List<ChatMessage>,
    listState: LazyListState,
    previews: LinkPreviews,
    previewsOn: Boolean,
    showTyping: Boolean,
    workingText: String?,
    actions: MessageActions,
    modifier: Modifier = Modifier,
    /** The server is not reached: a failed reply offers the way to the connection settings. */
    onCheckConnection: (() -> Unit)? = null,
) {
    val zone = remember { ZoneId.systemDefault() }
    // What came before the server started over stays, folded at the top until asked for.
    val earlierCount = messages.count { it.earlier && !it.notice }
    var showEarlier by rememberSaveable { mutableStateOf(false) }
    val all = messages
    @Suppress("NAME_SHADOWING")
    val messages = if (showEarlier) all else all.filterNot { it.earlier }
    // Not a request folded above a new conversation: the agent no longer has it to retry or correct.
    val lastUserId = messages.lastOrNull { it.fromUser && !it.earlier }?.id
    // Under the latest reply, once it is complete: "Ascolta", and "Riprova" when it is no answer.
    // A picture after the reply's text does not hide its "Ascolta".
    val lastReply = messages.lastOrNull { it.fromUser || it.image == null }?.takeIf { !it.fromUser && !it.notice && it.alertId == null && !showTyping && workingText == null }
    val lastRequest = messages.lastOrNull { it.fromUser && !it.earlier }
    // "Correggi" under it once the turn is over, not while the answer is still coming.
    val editable = lastRequest?.takeIf { it.text.isNotBlank() && !showTyping && workingText == null }
    val scope = rememberCoroutineScope()
    val peekPx = with(LocalDensity.current) { EARLIER_PEEK.toPx() }
    // Following the conversation unless the person scrolled up to read: then new text does not pull them down.
    // Only the person's finger stops following: the list's own scrolling to the latest message must not, or a reply
    // arriving while it moves (and growing the list under it) would leave it believing the person scrolled away.
    var followLatest by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> followLatest = false
                // Let go at the bottom: following again (a drag that went nowhere, or down to the end).
                is DragInteraction.Stop, is DragInteraction.Cancel -> if (!listState.canScrollForward) followLatest = true
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward }.collect { more -> if (!more) followLatest = true }
    }
    // On new messages, not on folding the earlier ones open or closed: that keeps the place being read.
    LaunchedEffect(all.size, showTyping, workingText != null) {
        // Every message, one chip per day, and the dots or the status line after them.
        val last = messages.size + dayCount(messages, zone) + (if (earlierCount > 0) 1 else 0) +
            (if (showTyping || workingText != null || lastReply != null) 1 else 0) + (if (editable != null) 1 else 0) - 1
        if (last >= 0 && (followLatest || messages.lastOrNull()?.fromUser == true)) {
            followLatest = true
            listState.animateScrollToItem(last)
        }
    }
    val firstNew = firstNewOf(messages)
    // Opened, the list then moves up a little to show how the earlier conversation ended.
    var peekPending by remember { mutableStateOf(false) }
    LaunchedEffect(showEarlier) {
        if (!peekPending) return@LaunchedEffect
        peekPending = false
        listState.animateScrollBy(-peekPx)
    }
    Box(modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // Room under the header for the first message; it scrolls away with the list.
            contentPadding = PaddingValues(top = 16.dp, bottom = 8.dp),
        ) {
            // The line between the earlier conversation and this one: at the top while folded, under the earlier
            // messages once open.
            fun toggleItem() = item(key = "earlier") {
                EarlierToggle(showEarlier) {
                    // Opened or folded, the line stays where it was on the screen (folded, nothing is above it: it goes
                    // to the top). Asked of the list in the same frame as the change, so no frame shows the list at
                    // the old position over the new items; not left to the list either, which would keep the line at
                    // the top, on the oldest message.
                    val wasAt = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "earlier" }?.offset ?: 0
                    val opening = !showEarlier
                    val after = if (opening) all else all.filterNot { it.earlier }
                    val first = firstNewOf(after)
                    showEarlier = opening
                    peekPending = opening
                    listState.requestScrollToItem(first + dayCount(after.take(first), zone), -wasAt)
                }
            }
            messages.forEachIndexed { index, message ->
                if (earlierCount > 0 && index == firstNew) toggleItem()
                val previous = messages.getOrNull(index - 1)
                val day = day(message.time, zone)
                // The opening of a restarted conversation carries its own day, so no chip above it.
                if (!message.notice && (previous == null || day(previous.time, zone) != day)) {
                    item(key = "day-${message.id}") { DayChip(day) }
                }
                if (message.notice) {
                    item(key = message.id) { OpeningHeader(message.text, day) }
                    return@forEachIndexed
                }
                message.alertId?.let { alertId ->
                    item(key = message.id) { AlertLine(message.text, message.time) { actions.openAlert(alertId) } }
                    return@forEachIndexed
                }
                val startsGroup = previous == null || previous.fromUser != message.fromUser || previous.notice ||
                    day(previous.time, zone) != day
                item(key = message.id) {
                    MessageBubble(
                        message,
                        previews,
                        previewsOn,
                        startsGroup = startsGroup,
                        canRetry = message.id == lastUserId,
                        actions = actions,
                        modifier = Modifier.padding(top = if (startsGroup) 10.dp else 3.dp),
                    )
                }
                if (message.id == editable?.id) {
                    item(key = "edit-${message.id}") { EditAction { actions.edit(message) } }
                }
            }
            if (earlierCount > 0 && firstNew == messages.size) toggleItem()
            if (lastReply != null) {
                item(key = "after-${lastReply.id}") {
                    ReplyActions(
                        onListen = if (lastReply.failed) null else { { actions.readAloud(lastReply) } },
                        onRetry = lastRequest?.takeIf { lastReply.failed }?.let { request -> { actions.retry(request) } },
                        onCheck = onCheckConnection?.takeIf { lastReply.failed },
                    )
                }
            }
            if (workingText != null) {
                item(key = "status") { WorkingStatus(workingText, Modifier.padding(horizontal = 4.dp, vertical = 10.dp)) }
            } else if (showTyping) {
                item(key = "typing") { Box(Modifier.padding(top = 10.dp)) { TypingBubble() } }
            }
        }
        val showDown by remember { derivedStateOf { listState.canScrollForward && !followLatest } }
        AnimatedVisibility(
            visible = showDown,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
        ) {
            val label = stringResource(R.string.scroll_to_latest)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
                    .semantics { contentDescription = label }
                    .clickable {
                        followLatest = true
                        scope.launch { listState.animateScrollToItem(listState.layoutInfo.totalItemsCount - 1) }
                    },
                contentAlignment = Alignment.Center,
            ) { Icons.Down(MaterialTheme.colorScheme.onSurface) }
        }
    }
}

/** Where the line between the earlier conversation and this one goes among [messages]: before the first new one. */
private fun firstNewOf(messages: List<ChatMessage>): Int =
    messages.indexOfFirst { !it.earlier }.let { if (it < 0) messages.size else it }

/** How much of the earlier conversation shows above the line once it is opened. */
private val EARLIER_PEEK = 160.dp

private fun day(time: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()

/** How many day chips the list shows: one where the day changes, none over an opening (it shows its day itself). */
private fun dayCount(messages: List<ChatMessage>, zone: ZoneId) = messages.indices.count { i ->
    val message = messages[i]
    !message.notice && (i == 0 || day(messages[i - 1].time, zone) != day(message.time, zone))
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN)

@Composable
private fun DayChip(day: LocalDate) {
    val today = LocalDate.now()
    val label = when (day) {
        today -> stringResource(R.string.day_today)
        today.minusDays(1) -> stringResource(R.string.day_yesterday)
        else -> day.format(DAY).replaceFirstChar { it.uppercase() }
    }
    Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp), contentAlignment = Alignment.Center) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: ChatMessage,
    previews: LinkPreviews,
    previewsOn: Boolean,
    startsGroup: Boolean,
    canRetry: Boolean,
    actions: MessageActions,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val user = message.fromUser
    var menu by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    // The long-press menu's main entries, also as actions a screen reader offers on the message.
    val replyLabel = stringResource(R.string.msg_reply)
    val listenLabel = stringResource(R.string.msg_read_aloud)
    val editLabel = stringResource(R.string.msg_edit)
    val retryLabel = stringResource(R.string.msg_retry)
    val moreLabel = stringResource(R.string.msg_more)
    val a11yActions = remember(message, canRetry, actions) {
        buildList {
            add(CustomAccessibilityAction(replyLabel) { actions.reply(message); true })
            if (!user && message.text.isNotEmpty()) add(CustomAccessibilityAction(listenLabel) { actions.readAloud(message); true })
            if (user && canRetry && message.text.isNotEmpty()) add(CustomAccessibilityAction(editLabel) { actions.edit(message); true })
            if (canRetry) add(CustomAccessibilityAction(retryLabel) { actions.retry(message); true })
        }
    }
    val maxWidth = (LocalConfiguration.current.screenWidthDp * 0.84f).dp
    val time = remember(message.time) { Instant.ofEpochMilli(message.time).atZone(ZoneId.systemDefault()).format(TIME) }
    // Grouped bubbles: on the sender's side the corners are tight between messages of a group and only the first one
    // starts round, so the group reads as one block ending in a "tail" corner.
    val big = 18.dp
    val small = 5.dp
    val sideTop = if (startsGroup) big else small
    val shape = if (user) RoundedCornerShape(topStart = big, topEnd = sideTop, bottomStart = big, bottomEnd = small)
    else RoundedCornerShape(topStart = sideTop, topEnd = big, bottomStart = small, bottomEnd = big)
    // A reply that is no answer (server unreachable, interrupted): marked by colour and by a sign and a word, so it
    // still reads as an error when rereading the chat, after "Riprova" has gone.
    val failed = !user && message.failed
    val content = if (user) colors.onPrimaryContainer else if (failed) colors.onSurfaceVariant else colors.onSurface
    val metaColor = content.copy(alpha = 0.6f)
    val failedLabel = stringResource(R.string.msg_failed_label)
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        Box {
            Surface(
                shape = shape,
                color = if (user) colors.primaryContainer else colors.surfaceContainer,
                contentColor = content,
                border = if (user) null else BorderStroke(1.dp, if (failed) colors.error else colors.outlineVariant),
                modifier = Modifier
                    .widthIn(max = maxWidth)
                    .clip(shape)
                    .semantics { customActions = a11yActions }
                    // A long press opens the menu; a tap does nothing, so a screen reader offers no "double tap" on it.
                    .pointerInput(Unit) { detectTapGestures(onLongPress = { menu = true }) }
                    .semantics { onLongClick(moreLabel) { menu = true; true } },
            ) {
                Column {
                    if (failed) {
                        Text(
                            "!  $failedLabel",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.error,
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
                        )
                    }
                    message.quote?.let { QuoteLine(it, content, Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp)) }
                    message.image?.let {
                        if (user) SentPhoto(it, message.photo, onLongPress = { menu = true }, onAttachAgain = actions.attachAgain)
                        else AgentPicture(it, message.photo, onLongPress = { menu = true })
                    }
                    message.file?.let { ReceivedFileCard(it, content) }
                    // With a link preview the time goes under it, as messaging apps do; otherwise at the end of the text.
                    val link = remember(message.text) { if (previewsOn) firstUrl(message.text) else null }
                    if (message.text.isNotEmpty()) {
                        Box {
                            MessageText(
                                message.text,
                                markdown = !user,
                                reserve = if (link == null) time else null,
                                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = if (link == null) 8.dp else 4.dp),
                            )
                            if (link == null) {
                                Text(
                                    time,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = metaColor,
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 6.dp),
                                )
                            }
                        }
                    }
                    if (link != null) {
                        LinkPreviewCard(link, previews, autoLoad = message.fromUser, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
                        Text(
                            time,
                            style = MaterialTheme.typography.labelSmall,
                            color = metaColor,
                            modifier = Modifier.align(Alignment.End).padding(end = 10.dp, bottom = 6.dp, top = 2.dp),
                        )
                    } else if (message.text.isEmpty()) {
                        Text(
                            time,
                            style = MaterialTheme.typography.labelSmall,
                            color = metaColor,
                            modifier = Modifier.align(Alignment.End).padding(end = 10.dp, bottom = 6.dp),
                        )
                    }
                }
            }
            MessageMenu(message, expanded = menu, canRetry = canRetry, actions = actions, onSelect = { selecting = true }, onDismiss = { menu = false })
        }
    }
    if (selecting) SelectTextDialog(message, onDismiss = { selecting = false })
}

/** The message answered by this one: a coloured bar and its first words, as messaging apps show a reply. */
@Composable
fun QuoteLine(text: String, color: Color, modifier: Modifier = Modifier, label: String? = null) {
    Row(modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
        Column {
            label?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            Text(text, style = MaterialTheme.typography.bodySmall, color = color.copy(alpha = 0.75f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Above the input while a reply is being written: what it answers, and a cross to drop it. */
@Composable
fun ReplyBar(message: ChatMessage, onCancel: () -> Unit) = QuoteBar(
    message,
    label = stringResource(if (message.fromUser) R.string.reply_to_self else R.string.reply_to_agent),
    cancel = stringResource(R.string.reply_cancel),
    onCancel = onCancel,
)

/** Above the input while a correction is being written: the request it will replace, and a cross to keep that one. */
@Composable
fun CorrectionBar(message: ChatMessage, onCancel: () -> Unit) = QuoteBar(
    message,
    label = stringResource(R.string.correction_of),
    cancel = stringResource(R.string.correction_cancel),
    onCancel = onCancel,
)

@Composable
private fun QuoteBar(message: ChatMessage, label: String, cancel: String, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).background(colors.surfaceContainer, RoundedCornerShape(14.dp)).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            QuoteLine(remember(message) { quoteOf(message) }, colors.onSurface, label = label)
        }
        Box(
            Modifier.size(36.dp).clip(CircleShape).semantics { contentDescription = cancel }.clickable(onClick = onCancel),
            contentAlignment = Alignment.Center,
        ) { Icons.Close(colors.onSurfaceVariant) }
    }
}

@Composable
private fun MessageMenu(
    message: ChatMessage,
    expanded: Boolean,
    canRetry: Boolean,
    actions: MessageActions,
    onSelect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val color = MaterialTheme.colorScheme.onSurface
    val shown = remember(message.text, message.fromUser) { if (message.fromUser) message.text else plainText(message.text) }
    val link = remember(message.text) { firstUrl(message.text) }
    val host = remember(link) { link?.let { dev.nanovoice.core.net.LinkPolicy.webLink(it)?.host } }
    NanoMenu(expanded = expanded, onDismiss = onDismiss) {
        NanoMenuItem(stringResource(R.string.msg_reply), { Icons.Reply(color) }) { onDismiss(); actions.reply(message) }
        if (!message.fromUser && message.image != null) {
            NanoMenuItem(stringResource(R.string.msg_share), { Icons.Share(color) }) { onDismiss(); sharePicture(context, message.image, message.photo) }
        }
        if (shown.isNotEmpty()) {
            NanoMenuItem(stringResource(R.string.msg_copy), { Icons.Copy(color) }) { onDismiss(); copy(context, shown) }
            NanoMenuItem(stringResource(R.string.msg_select), { Icons.Select(color) }) { onDismiss(); onSelect() }
            if (!message.fromUser) {
                NanoMenuItem(stringResource(R.string.msg_read_aloud), { Icons.Speaker(color) }) { onDismiss(); actions.readAloud(message) }
            }
            NanoMenuItem(stringResource(R.string.msg_share), { Icons.Share(color) }) { onDismiss(); share(context, shown) }
        }
        if (link != null && host != null) {
            NanoMenuItem(stringResource(R.string.msg_open_link, host), { Icons.Link(color) }) { onDismiss(); runCatching { uriHandler.openUri(link) } }
            NanoMenuItem(stringResource(R.string.msg_copy_link), { Icons.Copy(color) }) { onDismiss(); copy(context, link) }
        }
        // Only the latest request: a correction replaces it and its answer, and an older one has more after it.
        if (message.fromUser && canRetry && shown.isNotEmpty()) {
            NanoMenuItem(stringResource(R.string.msg_edit), { Icons.Keyboard(color) }) { onDismiss(); actions.edit(message) }
        }
        if (canRetry) NanoMenuItem(stringResource(R.string.msg_retry), { Icons.Retry(color) }) { onDismiss(); actions.retry(message) }
    }
}

/** "Seleziona testo": the message in a dialog where any part of it can be selected and copied. */
@Composable
private fun SelectTextDialog(message: ChatMessage, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.msg_select)) },
        text = {
            Box(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                SelectionContainer { MessageText(message.text, markdown = !message.fromUser) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.assistant_close)) } },
    )
}

private fun copy(context: Context, text: String) = copyText(context, text)

private fun share(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * A picture the agent sent (a chart, a photo): whole, as wide as the bubble, never cropped; a tap shows it on the whole
 * screen to zoom, with "Condividi", a long press the menu. A very tall one is shown smaller, with room at its sides.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AgentPicture(preview: ImageBitmap, full: AgentImage?, onLongPress: () -> Unit) {
    val context = LocalContext.current
    var viewing by remember { mutableStateOf(false) }
    Image(
        preview,
        contentDescription = stringResource(R.string.picture_from_agent),
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .padding(4.dp)
            .fillMaxWidth()
            .aspectRatio((preview.width.toFloat() / preview.height).coerceAtLeast(MIN_PICTURE_RATIO))
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = { viewing = true }, onLongClick = onLongPress),
    )
    if (viewing) {
        PhotoViewer(
            preview,
            full = full,
            onSearch = null,
            onDismiss = { viewing = false },
            onShare = { sharePicture(context, preview, full) },
            description = stringResource(R.string.picture_from_agent),
        )
    }
}

/**
 * A file of the agent that is not a picture (a PDF, a table): its name and size, "Apri" to hand it to an app of the
 * phone that opens that kind of file, "Salva" to copy it where the person chooses (Download, a cloud folder).
 */
@Composable
private fun ReceivedFileCard(file: ReceivedFile, content: Color) {
    val context = LocalContext.current
    val savedText = stringResource(R.string.file_saved)
    val notSavedText = stringResource(R.string.file_not_saved)
    val save = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument(file.mime),
    ) { target ->
        if (target == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            val source = receivedFileOf(context, file) ?: error("gone")
            context.contentResolver.openOutputStream(target)?.use { out -> source.inputStream().use { it.copyTo(out) } } ?: error("no stream")
        }.isSuccess
        android.widget.Toast.makeText(context, if (ok) savedText else notSavedText, android.widget.Toast.LENGTH_SHORT).show()
    }
    Column(Modifier.padding(start = 12.dp, end = 8.dp, top = 10.dp)) {
        Text(file.name, style = MaterialTheme.typography.titleSmall, color = content, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            stringResource(R.string.file_from_agent, humanSize(file.size)),
            style = MaterialTheme.typography.bodySmall,
            color = content.copy(alpha = 0.7f),
        )
        Row {
            TextButton(onClick = { openReceivedFile(context, file) }) { Text(stringResource(R.string.file_open)) }
            TextButton(onClick = { runCatching { save.launch(file.name) } }) { Text(stringResource(R.string.file_save)) }
        }
    }
}

private fun receivedFileOf(context: Context, file: ReceivedFile): java.io.File? =
    ReceivedFiles.resolve(ReceivedFiles.folderIn(context.filesDir), file)

/** Hands the file to an app that opens its type, with a read permission for that app only. */
private fun openReceivedFile(context: Context, file: ReceivedFile) {
    val source = receivedFileOf(context, file)
    if (source == null) {
        android.widget.Toast.makeText(context, R.string.file_gone, android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.photos", source)
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, file.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(view, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: android.content.ActivityNotFoundException) {
        android.widget.Toast.makeText(context, R.string.file_no_app, android.widget.Toast.LENGTH_LONG).show()
    }
}

/**
 * Hands a picture of the agent to another app: the picture as it came when the app still has it, otherwise the copy
 * the chat keeps. Through a file in the cache that only the chosen app may read, replaced on every share.
 */
private fun sharePicture(context: Context, preview: ImageBitmap, full: AgentImage?) {
    runCatching {
        val dir = java.io.File(context.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }
        val (bytes, ext, mime) = full?.let { Triple(it.bytes, it.mime.substringAfter('/').replace("jpeg", "jpg"), it.mime) }
            ?: Triple(
                java.io.ByteArrayOutputStream().also { preview.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(),
                "png",
                "image/png",
            )
        val file = java.io.File(dir, "immagine.$ext").apply { writeBytes(bytes) }
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.photos", file)
        // The clip too: the chooser's own preview reads the picture through it, with the same one-off permission.
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, uri) }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** A photo in the chat; a tap shows it on the whole screen (with the reverse image search there), a long press the menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SentPhoto(preview: ImageBitmap, photo: AgentImage?, onLongPress: () -> Unit, onAttachAgain: (() -> Unit)?) {
    val context = LocalContext.current
    var viewing by remember { mutableStateOf(false) }
    Box {
        Image(
            preview,
            contentDescription = stringResource(R.string.photo_sent),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .padding(4.dp)
                .widthIn(max = 260.dp)
                .heightIn(max = 260.dp)
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(enabled = true, onClick = { viewing = true }, onLongClick = onLongPress),
        )
    }
    if (viewing) {
        PhotoViewer(
            preview,
            full = photo,
            onSearch = photo?.let { { viewing = false; ImageSearchActivity.open(context, it, ImageSearchActivity.Engine.TinEye) } },
            onDismiss = { viewing = false },
            onAttachAgain = onAttachAgain?.let { attach -> { viewing = false; attach() } },
        )
    }
}

/** A popup menu drawn like the app's cards: rounded, its colours and outline, roomy items. */
@Composable
internal fun NanoMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        containerColor = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 6.dp,
        modifier = Modifier.padding(vertical = 2.dp),
        content = content,
    )
}

@Composable
internal fun NanoMenuItem(label: String, icon: @Composable () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = icon,
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
    )
}

/** Width over height below which a picture is shown smaller, so a tall one does not fill the screen. */
private const val MIN_PICTURE_RATIO = 0.75f
