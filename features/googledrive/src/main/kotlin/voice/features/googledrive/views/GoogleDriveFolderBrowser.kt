@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package voice.features.googledrive.views

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import voice.core.googledrive.GoogleDriveFolder
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR
import voice.core.ui.segmentedShape

@Composable
internal fun GoogleDriveFolderBrowser(
  state: DriveFolderBrowserState,
  onSelectRoot: (DriveRoot) -> Unit,
  onOpenFolder: (GoogleDriveFolder) -> Unit,
  onNavigateBreadcrumb: (Int) -> Unit,
  onToggleFolder: (GoogleDriveFolder) -> Unit,
  onRemoveSelectedFolder: (String) -> Unit,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val selectedIds = state.selectedFolders.mapTo(mutableSetOf()) { it.id }

  Column(modifier = modifier) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      RootChip(
        label = stringResource(StringsR.string.google_drive_folders_my_drive),
        selected = state.root == DriveRoot.MyDrive,
        onClick = { onSelectRoot(DriveRoot.MyDrive) },
      )
      RootChip(
        label = stringResource(StringsR.string.google_drive_folders_shared),
        selected = state.root == DriveRoot.SharedWithMe,
        onClick = { onSelectRoot(DriveRoot.SharedWithMe) },
      )
    }

    if (state.breadcrumbs.isNotEmpty()) {
      Spacer(Modifier.height(6.dp))
      BreadcrumbsRow(
        root = state.root,
        breadcrumbs = state.breadcrumbs,
        onNavigateBreadcrumb = onNavigateBreadcrumb,
      )
      val currentFolder = state.currentFolder
      if (currentFolder != null) {
        Spacer(Modifier.height(6.dp))
        SelectCurrentFolderRow(
          folder = currentFolder,
          selected = currentFolder.id in selectedIds,
          onToggle = { onToggleFolder(currentFolder) },
        )
      }
    }

    if (state.selectedFolders.isNotEmpty()) {
      Spacer(Modifier.height(10.dp))
      Text(
        text = stringResource(StringsR.string.google_drive_folders_selected),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(6.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        state.selectedFolders.forEach { folder ->
          InputChip(
            selected = true,
            onClick = { onRemoveSelectedFolder(folder.id) },
            label = {
              Text(
                text = folder.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            },
            trailingIcon = {
              Icon(
                painter = painterResource(UiR.drawable.ic_close),
                contentDescription =
                  stringResource(StringsR.string.library_search_recent_remove, folder.name),
                modifier = Modifier.size(16.dp),
              )
            },
          )
        }
      }
    }

    Spacer(Modifier.height(12.dp))
    Box(
      modifier = Modifier.fillMaxWidth().weight(1F),
      contentAlignment = Alignment.Center,
    ) {
      when {
        state.loading -> {
          LoadingIndicator(Modifier.size(48.dp))
        }
        state.error != null -> {
          BrowserErrorState(
            error = state.error,
            onRetry = onRetry,
          )
        }
        state.folders.isEmpty() -> {
          Text(
            text = stringResource(StringsR.string.google_drive_folders_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(24.dp),
          )
        }
        else -> {
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
          ) {
            itemsIndexed(
              items = state.folders,
              key = { _, folder -> folder.id },
            ) { index, folder ->
              DriveFolderRow(
                folder = folder,
                selected = folder.id in selectedIds,
                shape = segmentedShape(index, state.folders.size),
                onOpen = { onOpenFolder(folder) },
                onToggle = { onToggleFolder(folder) },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun RootChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    leadingIcon =
      if (selected) {
        {
          Icon(
            painter = painterResource(UiR.drawable.ic_check),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
        }
      } else {
        null
      },
    label = { Text(label) },
  )
}

@Composable
private fun BreadcrumbsRow(
  root: DriveRoot,
  breadcrumbs: List<DriveBreadcrumb>,
  onNavigateBreadcrumb: (Int) -> Unit,
) {
  val scrollState = rememberScrollState()
  LaunchedEffect(breadcrumbs.size) {
    scrollState.animateScrollTo(scrollState.maxValue)
  }
  val rootLabel =
    stringResource(
      when (root) {
        DriveRoot.MyDrive -> StringsR.string.google_drive_folders_my_drive
        DriveRoot.SharedWithMe -> StringsR.string.google_drive_folders_shared
      },
    )
  Row(
    modifier = Modifier.fillMaxWidth().horizontalScroll(scrollState),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    TextButton(
      onClick = { onNavigateBreadcrumb(-1) },
      contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
      Text(rootLabel)
    }
    breadcrumbs.forEachIndexed { index, crumb ->
      Icon(
        painter = painterResource(UiR.drawable.ic_chevron_right),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(16.dp),
      )
      TextButton(
        onClick = { onNavigateBreadcrumb(index) },
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
      ) {
        Text(
          text = crumb.name,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun SelectCurrentFolderRow(
  folder: GoogleDriveFolder,
  selected: Boolean,
  onToggle: () -> Unit,
) {
  Surface(
    onClick = onToggle,
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65F),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        painter = painterResource(UiR.drawable.ic_folder),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSecondaryContainer,
      )
      Spacer(Modifier.width(12.dp))
      Text(
        text = stringResource(StringsR.string.google_drive_folders_select_current, folder.name),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1F),
      )
      Checkbox(
        checked = selected,
        onCheckedChange = { onToggle() },
      )
    }
  }
}

@Composable
private fun DriveFolderRow(
  folder: GoogleDriveFolder,
  selected: Boolean,
  shape: Shape,
  onOpen: () -> Unit,
  onToggle: () -> Unit,
) {
  Surface(
    shape = shape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .heightIn(min = 56.dp)
          .clickable(onClick = onOpen)
          .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        painter = painterResource(UiR.drawable.ic_folder),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.width(14.dp))
      Text(
        text = folder.name,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1F),
      )
      Icon(
        painter = painterResource(UiR.drawable.ic_chevron_right),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
      Spacer(Modifier.width(4.dp))
      Checkbox(
        checked = selected,
        onCheckedChange = { onToggle() },
      )
    }
  }
}

@Composable
private fun BrowserErrorState(
  error: DriveFolderBrowserError,
  onRetry: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Icon(
      painter = painterResource(UiR.drawable.ic_cloud_off),
      contentDescription = null,
      tint = MaterialTheme.colorScheme.error,
      modifier = Modifier.size(32.dp),
    )
    Text(
      text =
        stringResource(
          when (error) {
            DriveFolderBrowserError.Unreachable ->
              StringsR.string.google_drive_folders_error_unreachable
            DriveFolderBrowserError.Unauthorized ->
              StringsR.string.google_drive_folders_error_unauthorized
            DriveFolderBrowserError.Failed -> StringsR.string.google_drive_folders_error_failed
          },
        ),
      style = MaterialTheme.typography.bodyLarge,
      textAlign = TextAlign.Center,
    )
    OutlinedButton(onClick = onRetry) {
      Text(stringResource(StringsR.string.audiobookshelf_settings_try_again))
    }
  }
}
