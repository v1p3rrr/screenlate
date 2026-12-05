package com.vpr.screenlate.update

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.ui.theme.LocalEInk
import com.vpr.screenlate.update.ReleaseNotesMarkdown.Block
import com.vpr.screenlate.update.ReleaseNotesMarkdown.Inline
import com.vpr.screenlate.update.ReleaseNotesMarkdown.ListItem

/** Renders parsed GitHub release notes Markdown inside the changelog dialog. */
@Composable
fun ReleaseNotesView(
    blocks: List<Block>,
    releaseTag: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        blocks.forEachIndexed { index, block ->
            ReleaseNoteBlockView(block = block, keyPrefix = "$releaseTag-$index")
        }
    }
}

@Composable
private fun ReleaseNoteBlockView(block: Block, keyPrefix: String) {
    when (block) {
        is Block.Heading -> {
            val style = when (block.level) {
                1 -> MaterialTheme.typography.titleMedium
                2 -> MaterialTheme.typography.titleSmall
                else -> MaterialTheme.typography.labelLarge
            }
            Text(
                text = rememberInlineAnnotatedString(block.inlines),
                style = style.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.semantics { heading() },
            )
        }
        is Block.Section -> CollapsibleSectionView(block = block, sectionKey = keyPrefix)
        is Block.ListBlock -> ListBlockView(list = block, keyPrefix = keyPrefix)
        is Block.BlockQuote -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    block.blocks.forEachIndexed { idx, inner ->
                        ReleaseNoteBlockView(block = inner, keyPrefix = "$keyPrefix-q$idx")
                    }
                }
            }
        }
        is Block.CodeBlock -> {
            val eInk = LocalEInk.current
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = if (eInk) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = block.code,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp),
                )
            }
        }
        is Block.Paragraph -> {
            Text(
                text = rememberInlineAnnotatedString(block.inlines),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Block.Divider -> HorizontalDivider()
    }
}

@Composable
private fun CollapsibleSectionView(block: Block.Section, sectionKey: String) {
    var expanded by rememberSaveable(sectionKey) { mutableStateOf(true) }
    val eInk = LocalEInk.current
    val toggleLabel = stringResource(if (expanded) R.string.dictionaries_tasks_hide else R.string.dictionaries_tasks_show)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClickLabel = toggleLabel, onClick = { expanded = !expanded })
                .padding(vertical = 4.dp),
        ) {
            Text(
                text = rememberInlineAnnotatedString(block.title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (eInk) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            Icon(
                painter = painterResource(R.drawable.ic_expand_more),
                contentDescription = null,
                tint = if (eInk) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                modifier = Modifier.rotate(if (expanded) 180f else 0f),
            )
        }
        if (eInk) {
            if (expanded) {
                SectionBody(blocks = block.blocks, keyPrefix = sectionKey)
            }
        } else {
            AnimatedVisibility(visible = expanded) {
                SectionBody(blocks = block.blocks, keyPrefix = sectionKey)
            }
        }
    }
}

@Composable
private fun SectionBody(blocks: List<Block>, keyPrefix: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEachIndexed { idx, inner ->
            ReleaseNoteBlockView(block = inner, keyPrefix = "$keyPrefix-s$idx")
        }
    }
}

@Composable
private fun ListBlockView(list: Block.ListBlock, keyPrefix: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        list.items.forEachIndexed { idx, item ->
            val marker = if (list.ordered) "${idx + 1}." else "•"
            ListItemView(marker = marker, item = item, keyPrefix = "$keyPrefix-i$idx")
        }
    }
}

@Composable
private fun ListItemView(marker: String, item: ListItem, keyPrefix: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = marker,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 4.dp),
            )
            Text(
                text = rememberInlineAnnotatedString(item.inlines),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
        if (item.children.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(start = 18.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item.children.forEachIndexed { idx, child ->
                    ListBlockView(list = child, keyPrefix = "$keyPrefix-c$idx")
                }
            }
        }
    }
}

@Composable
private fun rememberInlineAnnotatedString(inlines: List<Inline>): AnnotatedString {
    val eInk = LocalEInk.current
    val uriHandler = LocalUriHandler.current
    val linkColor = if (eInk) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHigh
    return remember(inlines, linkColor, codeBackground, uriHandler) {
        buildAnnotatedString {
            appendInlines(inlines, linkColor, codeBackground) { url ->
                runCatching { uriHandler.openUri(url) }
            }
        }
    }
}

private fun AnnotatedString.Builder.appendInlines(
    inlines: List<Inline>,
    linkColor: androidx.compose.ui.graphics.Color,
    codeBackground: androidx.compose.ui.graphics.Color,
    onOpenUrl: (String) -> Unit,
) {
    for (inline in inlines) {
        when (inline) {
            is Inline.Text -> append(inline.text)
            is Inline.Bold -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                appendInlines(inline.children, linkColor, codeBackground, onOpenUrl)
                pop()
            }
            is Inline.Italic -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                appendInlines(inline.children, linkColor, codeBackground, onOpenUrl)
                pop()
            }
            is Inline.Strike -> {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                appendInlines(inline.children, linkColor, codeBackground, onOpenUrl)
                pop()
            }
            is Inline.Code -> {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground))
                append(inline.text)
                pop()
            }
            is Inline.Link -> {
                pushLink(
                    LinkAnnotation.Url(
                        url = inline.url,
                        styles = TextLinkStyles(
                            style = SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline,
                            ),
                        ),
                        linkInteractionListener = { onOpenUrl(inline.url) },
                    ),
                )
                appendInlines(inline.children, linkColor, codeBackground, onOpenUrl)
                pop()
            }
        }
    }
}
