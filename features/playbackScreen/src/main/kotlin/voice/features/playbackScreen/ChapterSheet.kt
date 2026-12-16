@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package voice.features.playbackScreen

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import voice.core.strings.R as StringsR
import voice.core.ui.NowPlayingBars
import voice.core.ui.R as UiR
import voice.core.ui.bookText
import voice.core.ui.segmentedShape

@Composable
internal fun ChapterSheet(
  dialogState: BookPlayDialogViewState.SelectChapterDialog,
  currentChapterNumber: Int,
  playing: Boolean,
  onChapterClick: (number: Int) -> Unit,
  onDismiss: () -> Unit,
  onChapterRoleChange: (number: Int, role: ChapterRole) -> Unit = { _, _ -> },
) {
  val items = dialogState.items
  val selectedIndex = items.indexOfFirst { it.number == currentChapterNumber }
  var editRoles by remember { mutableStateOf(false) }
  var expandedRoleNumber by remember { mutableStateOf<Int?>(null) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState =
      rememberBottomSheetState(
        initialValue = Hidden,
        enabledValues = setOf(Hidden, Expanded),
      ),
  ) {
    Row(
      modifier =
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        modifier = Modifier.weight(1F),
        text = stringResource(StringsR.string.playback_chapters_title),
        style = MaterialTheme.typography.headlineSmallEmphasized,
      )
      if (selectedIndex >= 0) {
        val activeItem = items[selectedIndex]
        val numberedCount = items.count { it.role == ChapterRole.Normal }
        val counterText =
          when (activeItem.role) {
            ChapterRole.Intro -> stringResource(StringsR.string.playback_chapter_role_intro)
            ChapterRole.Credits -> stringResource(StringsR.string.playback_chapter_role_credits)
            ChapterRole.Normal ->
              "${activeItem.displayNumber ?: (selectedIndex + 1)} / $numberedCount"
          }
        Text(
          text = counterText,
          style = MaterialTheme.typography.labelLargeEmphasized,
          color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(4.dp))
      }
      if (items.size > 1) {
        IconToggleButton(
          checked = editRoles,
          onCheckedChange = { enabled ->
            editRoles = enabled
            if (!enabled) expandedRoleNumber = null
          },
        ) {
          Icon(
            painter =
              painterResource(if (editRoles) UiR.drawable.ic_check else UiR.drawable.ic_edit),
            contentDescription =
              stringResource(
                if (editRoles) StringsR.string.common_action_done
                else StringsR.string.playback_chapter_edit_roles,
              ),
          )
        }
      }
    }
    val initialFirstVisibleItemIndex = (selectedIndex - 1).coerceAtLeast(0)
    LazyColumn(
      state = rememberLazyListState(initialFirstVisibleItemIndex = initialFirstVisibleItemIndex),
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      itemsIndexed(items, key = { _, item -> item.number }) { index, chapter ->
        val expanded = expandedRoleNumber == chapter.number
        ChapterItem(
          chapter = chapter,
          active = index == selectedIndex,
          played = selectedIndex >= 0 && index < selectedIndex,
          playing = playing,
          editRoles = editRoles,
          expanded = expanded,
          shape = segmentedShape(index = index, count = items.size),
          onClick = {
            if (editRoles) {
              expandedRoleNumber = if (expanded) null else chapter.number
            } else {
              onChapterClick(chapter.number)
            }
          },
          onToggleRoleEditor = {
            expandedRoleNumber = if (expanded) null else chapter.number
          },
          onSelectRole = { role ->
            onChapterRoleChange(chapter.number, role)
            if (!editRoles) expandedRoleNumber = null
          },
        )
      }
    }
  }
}

@Composable
private fun ChapterItem(
  chapter: BookPlayDialogViewState.SelectChapterDialog.ItemViewState,
  active: Boolean,
  played: Boolean,
  playing: Boolean,
  editRoles: Boolean,
  expanded: Boolean,
  shape: Shape,
  onClick: () -> Unit,
  onToggleRoleEditor: () -> Unit,
  onSelectRole: (ChapterRole) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val haptics = LocalHapticFeedback.current
  val currentDescription =
    stringResource(StringsR.string.playback_chapter_current_content_description)
  val editRolesLabel = stringResource(StringsR.string.playback_chapter_edit_roles)
  val badgeShape =
    when {
      active -> MaterialShapes.Cookie9Sided.toShape()
      chapter.role == ChapterRole.Normal -> CircleShape
      else -> MaterialShapes.Clover4Leaf.toShape()
    }
  val badgeContainerColor =
    when {
      active -> colors.primary
      chapter.role == ChapterRole.Normal -> colors.secondaryContainer
      else -> colors.tertiaryContainer
    }
  val badgeContentColor =
    when {
      active -> colors.onPrimary
      chapter.role == ChapterRole.Normal -> colors.onSecondaryContainer
      else -> colors.onTertiaryContainer
    }
  val badgeLabel =
    when (chapter.role) {
      ChapterRole.Intro -> "I"
      ChapterRole.Credits -> "C"
      ChapterRole.Normal -> (chapter.displayNumber ?: chapter.number).toString()
    }
  val fallbackName =
    when (chapter.role) {
      ChapterRole.Intro -> stringResource(StringsR.string.playback_chapter_role_intro)
      ChapterRole.Credits -> stringResource(StringsR.string.playback_chapter_role_credits)
      ChapterRole.Normal ->
        stringResource(
          StringsR.string.playback_chapter_unnamed,
          chapter.displayNumber ?: chapter.number,
        )
    }

  Surface(
    modifier = modifier.fillMaxWidth().clip(shape).animateContentSize(),
    shape = shape,
    color = if (active) colors.primaryContainer else colors.surfaceContainerHigh,
    contentColor = if (active) colors.onPrimaryContainer else colors.onSurface,
  ) {
    Column {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .combinedClickable(
              onClick = onClick,
              onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onToggleRoleEditor()
              },
              onLongClickLabel = editRolesLabel,
            )
            .semantics {
              selected = active
              if (active) contentDescription = currentDescription
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier =
            Modifier.size(44.dp)
              .background(
                color = badgeContainerColor,
                shape = badgeShape,
              ),
          contentAlignment = Alignment.Center,
        ) {
          if (active) {
            NowPlayingBars(playing = playing, color = colors.onPrimary)
          } else {
            Text(
              text = badgeLabel,
              style = MaterialTheme.typography.labelLargeEmphasized,
              color = badgeContentColor,
            )
          }
        }
        Spacer(Modifier.width(16.dp))
        val nameStyle =
          if (active) MaterialTheme.typography.titleMediumEmphasized
          else MaterialTheme.typography.bodyLarge
        Text(
          modifier = Modifier.weight(1F),
          text = chapter.name ?: fallbackName,
          style = if (chapter.name != null) nameStyle.bookText() else nameStyle,
          color = if (played) colors.onSurfaceVariant else Color.Unspecified,
        )
        Spacer(Modifier.width(12.dp))
        Text(
          text = chapter.time,
          style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
          color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
        )
        if (editRoles) {
          Spacer(Modifier.width(8.dp))
          Icon(
            painter = painterResource(UiR.drawable.ic_expand_more),
            contentDescription = null,
            tint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
            modifier =
              Modifier.size(20.dp).graphicsLayer {
                rotationZ = if (expanded) 180F else 0F
              },
          )
        }
      }
      AnimatedVisibility(
        visible = expanded,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
          ROLE_OPTIONS.forEachIndexed { index, (role, labelRes) ->
            ToggleButton(
              checked = chapter.role == role,
              onCheckedChange = {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onSelectRole(role)
              },
              modifier = Modifier.weight(1F).semantics { this.role = Role.RadioButton },
              shapes =
                when (index) {
                  0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                  ROLE_OPTIONS.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                  else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
            ) {
              Text(
                text = stringResource(labelRes),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }
  }
}

private data class RoleOption(
  val role: ChapterRole,
  @param:StringRes val labelRes: Int,
)

private val ROLE_OPTIONS =
  listOf(
    RoleOption(role = ChapterRole.Intro, labelRes = StringsR.string.playback_chapter_role_intro),
    RoleOption(role = ChapterRole.Normal, labelRes = StringsR.string.playback_chapter_role_chapter),
    RoleOption(
      role = ChapterRole.Credits,
      labelRes = StringsR.string.playback_chapter_role_credits,
    ),
  )
