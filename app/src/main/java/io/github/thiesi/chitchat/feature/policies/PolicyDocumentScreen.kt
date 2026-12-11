package io.github.thiesi.chitchat.feature.policies

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.policies.DocumentBlock
import io.github.thiesi.chitchat.core.policies.DocumentLanguage
import io.github.thiesi.chitchat.core.policies.DocumentInline
import io.github.thiesi.chitchat.core.policies.FormattedDocument
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.ui.ExternalLinkChoice
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.LocalPinnedActions
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.noBreakDate
import java.time.OffsetDateTime
import kotlinx.coroutines.launch

/**
 * The document screen (play-readiness.md §1, P-176): a hosted document's Markdown through the bounded formatter (never
 * server HTML, no WebView); an external one as its host with Open in browser for `https` only; NotPublished as a
 * plain line. Every link inside goes through the explicit external choice. Memory only while open.
 */
@Composable
fun PolicyDocumentScreen(model: PolicyDocumentViewModel, name: PolicyDocumentName, installation: String) {
    val ui by model.state.collectAsStateWithLifecycle()
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag("policy_document"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(policyTitle(name), installation),
            Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        when (val status = ui?.takeIf { it.name == name }?.status ?: PolicyDocumentStatus.Loading) {
            PolicyDocumentStatus.Loading -> Text(stringResource(R.string.policy_loading), Modifier.testTag("policy_loading"))
            is PolicyDocumentStatus.Failed -> {
                InlineError(stringResource(R.string.policy_failed))
                PrimaryButton(onClick = model::retry, modifier = Modifier.fillMaxWidth().testTag("policy_retry")) { Text(stringResource(R.string.retry)) }
            }
            PolicyDocumentStatus.NotPublished ->
                Text(stringResource(R.string.policy_not_published, installation), Modifier.testTag("policy_not_published"))
            is PolicyDocumentStatus.External -> {
                val https = status.url.startsWith("https:", ignoreCase = true)
                Text(stringResource(R.string.policy_external, installation))
                Text(runCatching { status.url.toUri().host }.getOrNull().orEmpty(), Modifier.testTag("policy_external_host"),
                    fontWeight = FontWeight.SemiBold)
                if (https) PrimaryButton(onClick = { choice = status.url }, modifier = Modifier.fillMaxWidth().testTag("policy_open_external")) {
                    Text(stringResource(R.string.a11y_feedback_open_web))
                }
                else Text(stringResource(R.string.policy_external_insecure), Modifier.testTag("policy_external_insecure"))
            }
            is PolicyDocumentStatus.Hosted -> {
                caption(name, status.document.version, status.document.updatedAt)?.let {
                    Text(it, color = ChitChatTheme.colors.textMuted, modifier = Modifier.testTag("policy_caption"))
                }
                // #435 (PL): the main text is the binding one and always comes first, whatever the phone's language; a
                // translation follows under its own heading, reached by the jump link under the caption, as on the web.
                val translation = status.document.translation?.let { it to (status.translation ?: return@let null) }
                val sectionHeading = remember { SectionAnchor() }
                if (translation != null) TranslationJump(translation.first.lang, sectionHeading)
                DocumentBody(status.formatted, status.document.lang, "policy_body") { choice = it }
                if (translation != null) TranslationSection(translation.first.lang, translation.second, sectionHeading) { choice = it }
            }
        }
    }
    choice?.let { url ->
        ExternalLinkChoice(url, stringResource(R.string.policy_link_title), "policy_link") { choice = null }
    }
}

/** One document part: its blocks, each marked with [lang] when the server named it (#435). */
@Composable
private fun DocumentBody(formatted: FormattedDocument, lang: DocumentLanguage?, tag: String, onLink: (String) -> Unit) {
    Column(Modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Consecutive list items form one list with 8dp between items (play-readiness.md §1).
        groupLists(formatted.blocks).forEachIndexed { index, group ->
            // Headings get 8dp more above them than other blocks, except at the very top (J, PR #267).
            if (group.size == 1 && group[0] is DocumentBlock.Heading && index > 0)
                androidx.compose.foundation.layout.Box(Modifier.padding(top = 8.dp)) { DocumentBlockView(group[0], lang, onLink) }
            else if (group.size == 1 && group[0] !is DocumentBlock.ListItem) DocumentBlockView(group[0], lang, onLink)
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                group.forEach { item -> DocumentBlockView(item, lang, onLink) }
            }
        }
    }
}

/** Where the translation's heading sits, read only at the jump link's tap. Not state. */
private class SectionAnchor { var coordinates: LayoutCoordinates? = null }

/** The translation's heading, in its own language: the web page's "English version" / "Deutsche Fassung". */
@Composable
private fun translationHeading(lang: DocumentLanguage) = AnnotatedString(stringResource(when (lang) {
    DocumentLanguage.EN -> R.string.policy_translation_en
    DocumentLanguage.DE -> R.string.policy_translation_de
})).inLanguage(lang)

/**
 * #435 (PL): under the caption, a link labelled with the translation's heading. The tap scrolls the heading to the top of
 * the screen's scroller and does nothing else: no focus, input or accessibility focus moves (TalkBack reaches the heading
 * by heading navigation).
 */
@Composable
private fun TranslationJump(lang: DocumentLanguage, anchor: SectionAnchor) {
    val slot = LocalPinnedActions.current
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
            val frame = slot?.frame?.takeIf { it.isAttached } ?: return@clickable
            val heading = anchor.coordinates?.takeIf { it.isAttached } ?: return@clickable
            val distance = frame.localBoundingBoxOf(heading, clipBounds = false).top
            scope.launch { slot.scrollBy?.invoke(distance) }
        }.testTag("policy_translation_jump"), verticalAlignment = Alignment.CenterVertically) {
        // PL: the glyph follows the label, centred on its first line (a wrapped label at 200% keeps it there).
        val style = MaterialTheme.typography.bodyLarge.inLanguage(lang)
        val firstLine = with(LocalDensity.current) { style.lineHeight.toDp() }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            Text(translationHeading(lang), Modifier.weight(1f, fill = false), color = ChitChatTheme.colors.steward,
                textDecoration = TextDecoration.Underline, style = style)
            Icon(painterResource(R.drawable.ic_arrow_down), contentDescription = null,
                Modifier.padding(top = ((firstLine - 24.dp) / 2).coerceAtLeast(0.dp)), tint = ChitChatTheme.colors.steward)
        }
    }
}

/**
 * #435 (PL): the web's section break (border-top): 32dp above a 1dp outline divider, 24dp below it, then the heading in
 * the Lantern Title and the translation in the main text's block spacing. Nothing here calls it binding or not.
 */
@Composable
private fun TranslationSection(lang: DocumentLanguage, formatted: FormattedDocument, anchor: SectionAnchor, onLink: (String) -> Unit) {
    // The screen's Column already puts 16dp above this block.
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        HorizontalDivider(Modifier.testTag("policy_translation_divider"), thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
        Text(translationHeading(lang), Modifier.padding(top = 8.dp).onGloballyPositioned { anchor.coordinates = it }
            .semantics { heading() }.testTag("policy_translation_heading"), style = MaterialTheme.typography.titleLarge.inLanguage(lang))
        DocumentBody(formatted, lang, "policy_translation_body", onLink)
    }
}

/** [this] marked with [lang] for TalkBack and line breaking (a LocaleSpan in the accessibility text); null leaves it. */
private fun AnnotatedString.inLanguage(lang: DocumentLanguage?): AnnotatedString = if (lang == null) this else
    buildAnnotatedString { append(this@inLanguage); addStyle(SpanStyle(localeList = LocaleList(lang.tag)), 0, length) }

/**
 * PL (#435 J): German text breaks a compound wider than the line at a syllable with a hyphen, never mid-word without
 * one. The style carries the locale too, so the paragraph's hyphenation patterns are German. English and unknown parts
 * keep today's style.
 */
private fun TextStyle.inLanguage(lang: DocumentLanguage?): TextStyle = when (lang) {
    DocumentLanguage.DE -> copy(localeList = LocaleList(lang.tag), hyphens = Hyphens.Auto)
    DocumentLanguage.EN, null -> this
}

/** Runs of list items become one group; every other block stands alone. */
private fun groupLists(blocks: List<DocumentBlock>): List<List<DocumentBlock>> {
    val groups = mutableListOf<MutableList<DocumentBlock>>()
    blocks.forEach { block ->
        val last = groups.lastOrNull()
        if (block is DocumentBlock.ListItem && last != null && last.last() is DocumentBlock.ListItem) last += block
        else groups += mutableListOf(block)
    }
    return groups
}

@Composable
private fun caption(name: PolicyDocumentName, version: Int?, updatedAt: String?): String? {
    val locale = io.github.thiesi.chitchat.core.ui.shownLocale()
    val date = updatedAt?.let { runCatching { noBreakDate(OffsetDateTime.parse(it), locale) }.getOrNull() }
        ?: return null
    // Only rules have versions; privacy and terms show "Updated {date}" alone (hosted terms send version 0, read as null).
    return when (name) {
        PolicyDocumentName.RULES ->
            if (version != null) stringResource(R.string.policy_version_updated, version, date) else stringResource(R.string.policy_updated, date)
        PolicyDocumentName.PRIVACY, PolicyDocumentName.TERMS -> stringResource(R.string.policy_updated, date)
    }
}

@Composable
private fun DocumentBlockView(block: DocumentBlock, lang: DocumentLanguage?, onLink: (String) -> Unit) {
    val linkStyle = TextLinkStyles(SpanStyle(color = ChitChatTheme.colors.steward, textDecoration = TextDecoration.Underline))
    when (block) {
        // Level 2 is the Lantern Title (Bricolage 700); level 3 and below system sans SemiBold, sentence case (J1, PR #267).
        is DocumentBlock.Heading -> Text(annotated(block.content, linkStyle, onLink).inLanguage(lang), Modifier.semantics { heading() },
            style = (if (block.level <= 2) MaterialTheme.typography.titleLarge
                else MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)).inLanguage(lang))
        is DocumentBlock.Paragraph -> Text(annotated(block.content, linkStyle, onLink).inLanguage(lang),
            style = MaterialTheme.typography.bodyLarge.inLanguage(lang))
        is DocumentBlock.Plain -> Text(AnnotatedString(block.text).inLanguage(lang), style = MaterialTheme.typography.bodyLarge.inLanguage(lang))
        is DocumentBlock.ListItem -> Row(Modifier.padding(start = (block.indent * 16).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(AnnotatedString(if (block.ordered) "${block.number ?: 1}." else "•").inLanguage(lang),
                style = MaterialTheme.typography.bodyLarge.inLanguage(lang))
            Text(annotated(block.content, linkStyle, onLink).inLanguage(lang), style = MaterialTheme.typography.bodyLarge.inLanguage(lang))
        }
    }
}

/** Inline nodes as one annotated string; a link is a clickable annotation that only asks for the explicit choice. */
private fun annotated(nodes: List<DocumentInline>, linkStyle: TextLinkStyles, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    fun append(list: List<DocumentInline>) {
        list.forEach { node ->
            when (node) {
                is DocumentInline.Text -> append(node.text)
                is DocumentInline.Code -> append(node.text)
                is DocumentInline.Strong -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(node.content) }
                is DocumentInline.Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(node.content) }
                is DocumentInline.Link -> withLink(LinkAnnotation.Clickable(node.target, linkStyle) { onLink(node.target) }) { append(node.content) }
            }
        }
    }
    append(nodes)
}
