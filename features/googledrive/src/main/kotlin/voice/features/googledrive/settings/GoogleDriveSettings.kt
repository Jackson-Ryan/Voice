@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package voice.features.googledrive.settings

import android.text.format.Formatter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import coil3.compose.AsyncImage
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import java.text.NumberFormat
import kotlinx.coroutines.launch
import voice.core.common.rootGraphAs
import voice.core.data.BookId
import voice.core.data.download.BookDownloadState
import voice.core.data.download.WaitingFor
import voice.core.googledrive.GoogleDriveFolder
import voice.core.strings.R as StringsR
import voice.core.ui.AuroraBackground
import voice.core.ui.R as UiR
import voice.core.ui.ShapedIcon
import voice.core.ui.VoiceTheme
import voice.core.ui.bookText
import voice.core.ui.entrance
import voice.core.ui.plus
import voice.core.ui.rememberAnimationClock
import voice.core.ui.rememberCoverThumbnailRequest
import voice.core.ui.rememberEntranceState
import voice.core.ui.segmentedShape
import voice.features.googledrive.views.CloudHero
import voice.features.googledrive.views.DriveFolderBrowserState
import voice.features.googledrive.views.DriveRoot
import voice.features.googledrive.views.GoogleDriveFolderBrowser
import voice.navigation.Destination
import voice.navigation.NavEntryProvider

@ContributesTo(AppScope::class)
interface GoogleDriveSettingsGraph {
  val googleDriveSettingsViewModel: GoogleDriveSettingsViewModel
}

@BindingContainer
@ContributesTo(AppScope::class)
object GoogleDriveSettingsProvider {

  @Provides
  @IntoSet
  fun googleDriveSettingsNavEntryProvider(): NavEntryProvider<*> =
    NavEntryProvider<Destination.GoogleDriveSettings> { key ->
      NavEntry(key) {
        GoogleDriveSettings()
      }
    }
}

@Composable
private fun GoogleDriveSettings() {
  val viewModel = retain {
    rootGraphAs<GoogleDriveSettingsGraph>().googleDriveSettingsViewModel
  }
  val viewState = viewModel.viewState()
  GoogleDriveSettings(
    viewState = viewState,
    onBack = viewModel::onBack,
    onChooseFolders = { viewState?.let { viewModel.onOpenFolderPicker(it.folders) } },
    onDismissFolderPicker = viewModel::onDismissFolderPicker,
    onSaveFolders = viewModel::onSaveFolders,
    onSelectRoot = viewModel::onSelectRoot,
    onOpenFolder = viewModel::onOpenFolder,
    onNavigateBreadcrumb = viewModel::onNavigateBreadcrumb,
    onToggleFolder = viewModel::onToggleFolder,
    onRemoveSelectedFolder = viewModel::onRemoveSelectedFolder,
    onRetryFolders = viewModel::onRetryFolders,
    onDownloadOverMobileDataChange = viewModel::onDownloadOverMobileDataChange,
    onRemoveDownload = viewModel::onRemoveDownload,
    onRetryDownload = viewModel::onRetryDownload,
    onRemoveDownloads = viewModel::onRemoveDownloads,
    onSignInAgain = viewModel::onSignInAgain,
    onSyncNow = viewModel::onSyncNow,
    onSignOut = viewModel::onSignOut,
    onDismissSignOut = viewModel::onDismissSignOut,
    onConfirmSignOut = viewModel::onConfirmSignOut,
  )
}

@Composable
private fun GoogleDriveSettings(
  viewState: GoogleDriveSettingsViewState?,
  onBack: () -> Unit,
  onChooseFolders: () -> Unit,
  onDismissFolderPicker: () -> Unit,
  onSaveFolders: () -> Unit,
  onSelectRoot: (DriveRoot) -> Unit,
  onOpenFolder: (GoogleDriveFolder) -> Unit,
  onNavigateBreadcrumb: (Int) -> Unit,
  onToggleFolder: (GoogleDriveFolder) -> Unit,
  onRemoveSelectedFolder: (String) -> Unit,
  onRetryFolders: () -> Unit,
  onDownloadOverMobileDataChange: (Boolean) -> Unit,
  onRemoveDownload: (BookId) -> Unit,
  onRetryDownload: (BookId) -> Unit,
  onRemoveDownloads: () -> Unit,
  onSignInAgain: () -> Unit,
  onSyncNow: () -> Unit,
  onSignOut: () -> Unit,
  onDismissSignOut: () -> Unit,
  onConfirmSignOut: () -> Unit,
) {
  val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
  val clock = rememberAnimationClock(running = true)
  var entered by rememberSaveable { mutableStateOf(false) }
  val entrance = rememberEntranceState(animate = !entered)
  LaunchedEffect(Unit) { entered = true }
  BoxWithConstraints(Modifier.fillMaxSize()) {
    val showHero = LocalDensity.current.fontScale < 1.5F && maxHeight >= 480.dp
    AuroraBackground(
      clock = { clock.value },
      showStars = true,
      modifier = Modifier.fillMaxSize(),
    )
    Scaffold(
      modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
      containerColor = Color.Transparent,
      contentColor = MaterialTheme.colorScheme.onSurface,
      topBar = {
        LargeFlexibleTopAppBar(
          title = { Text(stringResource(StringsR.string.google_drive_title)) },
          navigationIcon = {
            IconButton(onClick = onBack) {
              Icon(
                painter = painterResource(UiR.drawable.ic_arrow_back),
                contentDescription = stringResource(StringsR.string.common_action_back),
              )
            }
          },
          colors =
            TopAppBarDefaults.topAppBarColors(
              containerColor = Color.Transparent,
              scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
          scrollBehavior = scrollBehavior,
        )
      },
    ) { contentPadding ->
      if (viewState == null) return@Scaffold
      Column(
        modifier =
          Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
              contentPadding +
                PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        if (showHero) {
          CloudHero(
            clock = { clock.value },
            syncing = viewState.status == GoogleDriveStatus.Syncing,
            modifier =
              Modifier.widthIn(max = 520.dp).fillMaxWidth().height(176.dp).entrance(entrance, 0),
          )
        }
        AccountIsland(
          viewState = viewState,
          clock = { clock.value },
          onSignInAgain = onSignInAgain,
          onSyncNow = onSyncNow,
          modifier = Modifier.entrance(entrance, 1),
        )
        FoldersIsland(
          folders = viewState.folders,
          onChooseFolders = onChooseFolders,
          modifier = Modifier.entrance(entrance, 2),
        )
        DownloadsIsland(
          viewState = viewState,
          onDownloadOverMobileDataChange = onDownloadOverMobileDataChange,
          onRemoveDownload = onRemoveDownload,
          onRetryDownload = onRetryDownload,
          onRemoveDownloads = onRemoveDownloads,
          modifier = Modifier.entrance(entrance, 3),
        )
        OutlinedButton(
          onClick = onSignOut,
          shapes = ButtonDefaults.shapes(),
          colors =
            ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
          modifier =
            Modifier.widthIn(max = 520.dp)
              .fillMaxWidth()
              .heightIn(min = ButtonDefaults.MediumContainerHeight)
              .entrance(entrance, 4),
        ) {
          Icon(
            painterResource(UiR.drawable.ic_logout),
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
          )
          Spacer(Modifier.width(ButtonDefaults.IconSpacing))
          Text(stringResource(StringsR.string.audiobookshelf_settings_sign_out))
        }
      }
      val pickerState = viewState.folderPicker
      if (pickerState != null) {
        FolderPickerSheet(
          state = pickerState,
          onDismiss = onDismissFolderPicker,
          onSave = onSaveFolders,
          onSelectRoot = onSelectRoot,
          onOpenFolder = onOpenFolder,
          onNavigateBreadcrumb = onNavigateBreadcrumb,
          onToggleFolder = onToggleFolder,
          onRemoveSelectedFolder = onRemoveSelectedFolder,
          onRetryFolders = onRetryFolders,
        )
      }
      if (viewState.confirmSignOut) {
        SignOutSheet(
          onDismiss = onDismissSignOut,
          onConfirm = onConfirmSignOut,
        )
      }
    }
  }
}

@Composable
private fun Island(
  title: String?,
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(
    modifier =
      modifier
        .widthIn(max = 520.dp)
        .fillMaxWidth()
        .background(
          MaterialTheme.colorScheme.surfaceContainer,
          MaterialTheme.shapes.extraLargeIncreased,
        )
        .animateContentSize(
          animationSpec =
            spring(
              dampingRatio = Spring.DampingRatioMediumBouncy,
              stiffness = Spring.StiffnessMediumLow,
            ),
        )
        .padding(20.dp),
  ) {
    if (title != null) {
      Text(
        modifier = Modifier.semantics { heading() },
        text = title,
        style = MaterialTheme.typography.titleMediumEmphasized,
      )
      Spacer(Modifier.height(12.dp))
    }
    content()
  }
}

@Composable
private fun RotatingDriveIcon(
  clock: () -> Float,
  syncing: Boolean,
) {
  val colors = MaterialTheme.colorScheme
  ShapedIcon(
    icon = UiR.drawable.ic_cloud,
    shape = MaterialShapes.Clover4Leaf,
    containerColor = colors.primary,
    contentColor = colors.onPrimary,
    size = 56.dp,
    shapeRotation = clock() * (if (syncing) 32F else 8F),
  )
}

@Composable
private fun AccountIsland(
  viewState: GoogleDriveSettingsViewState,
  clock: () -> Float,
  onSignInAgain: () -> Unit,
  onSyncNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  Island(title = null, modifier = modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      RotatingDriveIcon(
        clock = clock,
        syncing = viewState.status == GoogleDriveStatus.Syncing,
      )
      Spacer(Modifier.width(16.dp))
      Column(Modifier.weight(1F)) {
        Text(
          text = stringResource(StringsR.string.google_drive_title),
          style = MaterialTheme.typography.titleLarge,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text =
            stringResource(
              StringsR.string.audiobookshelf_settings_signed_in_as,
              viewState.email,
            ),
          style = MaterialTheme.typography.bodyMedium,
          color = colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Spacer(Modifier.height(16.dp))
    AnimatedContent(
      targetState = viewState.status,
      transitionSpec = { fadeIn() togetherWith fadeOut() },
      label = "driveStatus",
    ) { status ->
      val (icon, text) =
        when (status) {
          GoogleDriveStatus.Connected ->
            UiR.drawable.ic_cloud_done to StringsR.string.google_drive_status_connected
          GoogleDriveStatus.Syncing ->
            UiR.drawable.ic_sync to StringsR.string.google_drive_status_syncing
          GoogleDriveStatus.Offline ->
            UiR.drawable.ic_cloud_off to StringsR.string.google_drive_status_offline
          GoogleDriveStatus.NeedsLogin ->
            UiR.drawable.ic_person to StringsR.string.google_drive_status_needs_login
        }
      val needsLogin = status == GoogleDriveStatus.NeedsLogin
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .background(
              if (needsLogin) colors.errorContainer else colors.secondaryContainer,
              MaterialTheme.shapes.largeIncreased,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val contentColor = if (needsLogin) colors.onErrorContainer else colors.onSecondaryContainer
        if (status == GoogleDriveStatus.Syncing) {
          LoadingIndicator(Modifier.size(24.dp), color = contentColor)
        } else {
          Icon(painterResource(icon), contentDescription = null, tint = contentColor)
        }
        Spacer(Modifier.width(12.dp))
        Text(
          modifier = Modifier.weight(1F),
          text = stringResource(text),
          style = MaterialTheme.typography.bodyMedium,
          color = contentColor,
        )
        when (status) {
          GoogleDriveStatus.NeedsLogin ->
            TextButton(onClick = onSignInAgain) {
              Text(stringResource(StringsR.string.audiobookshelf_settings_sign_in_again))
            }
          GoogleDriveStatus.Offline ->
            TextButton(onClick = onSyncNow) {
              Text(stringResource(StringsR.string.audiobookshelf_settings_try_again))
            }
          GoogleDriveStatus.Connected ->
            TextButton(onClick = onSyncNow) {
              Text(stringResource(StringsR.string.google_drive_settings_sync_now))
            }
          GoogleDriveStatus.Syncing -> Unit
        }
      }
    }
    val lastError = viewState.lastError
    if (lastError != null) {
      Spacer(Modifier.height(8.dp))
      Text(
        text = lastError,
        style = MaterialTheme.typography.bodySmall,
        color = colors.onErrorContainer,
        modifier =
          Modifier.fillMaxWidth()
            .background(colors.errorContainer, MaterialTheme.shapes.largeIncreased)
            .padding(horizontal = 16.dp, vertical = 10.dp),
      )
    }
  }
}

@Composable
private fun FoldersIsland(
  folders: List<GoogleDriveFolder>,
  onChooseFolders: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Island(
    title = stringResource(StringsR.string.google_drive_settings_folders),
    modifier = modifier,
  ) {
    if (folders.isEmpty()) {
      Text(
        text = stringResource(StringsR.string.google_drive_settings_folders_none),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        folders.forEach { folder ->
          Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                painter = painterResource(UiR.drawable.ic_folder),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(
                text = folder.name,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }
    Spacer(Modifier.height(12.dp))
    OutlinedButton(
      onClick = onChooseFolders,
      shapes = ButtonDefaults.shapes(),
      modifier = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MediumContainerHeight),
    ) {
      Icon(
        painter = painterResource(UiR.drawable.ic_folder),
        contentDescription = null,
        modifier = Modifier.size(ButtonDefaults.IconSize),
      )
      Spacer(Modifier.width(ButtonDefaults.IconSpacing))
      Text(stringResource(StringsR.string.google_drive_settings_folders_choose))
    }
  }
}

@Composable
private fun DownloadsIsland(
  viewState: GoogleDriveSettingsViewState,
  onDownloadOverMobileDataChange: (Boolean) -> Unit,
  onRemoveDownload: (BookId) -> Unit,
  onRetryDownload: (BookId) -> Unit,
  onRemoveDownloads: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  Island(
    title = stringResource(StringsR.string.audiobookshelf_settings_downloads),
    modifier = modifier,
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(painterResource(UiR.drawable.ic_download_done), contentDescription = null)
      Spacer(Modifier.width(16.dp))
      Text(
        modifier = Modifier.weight(1F),
        text =
          if (viewState.usedBytes > 0) {
            stringResource(
              StringsR.string.audiobookshelf_settings_downloads_used,
              Formatter.formatShortFileSize(context, viewState.usedBytes),
            )
          } else {
            stringResource(StringsR.string.audiobookshelf_settings_downloads_none)
          },
        style = MaterialTheme.typography.bodyLarge,
      )
      if (viewState.usedBytes > 0) {
        TextButton(onClick = onRemoveDownloads) {
          Text(stringResource(StringsR.string.audiobookshelf_settings_downloads_remove))
        }
      }
    }
    if (viewState.downloads.isNotEmpty()) {
      Spacer(Modifier.height(12.dp))
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        viewState.downloads.forEachIndexed { index, download ->
          DownloadRow(
            download = download,
            shape = segmentedShape(index, viewState.downloads.size),
            onRemove = { onRemoveDownload(download.bookId) },
            onRetry = { onRetryDownload(download.bookId) },
          )
        }
      }
    }
    Spacer(Modifier.height(8.dp))
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .toggleable(
            value = viewState.downloadOverMobileData,
            role = Role.Switch,
            onValueChange = onDownloadOverMobileDataChange,
          )
          .heightIn(min = 56.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(painterResource(UiR.drawable.ic_network_cell), contentDescription = null)
      Spacer(Modifier.width(16.dp))
      Column(Modifier.weight(1F)) {
        Text(
          text = stringResource(StringsR.string.audiobookshelf_settings_mobile_data),
          style = MaterialTheme.typography.bodyLarge,
        )
        Text(
          text = stringResource(StringsR.string.audiobookshelf_settings_mobile_data_summary),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Spacer(Modifier.width(12.dp))
      Switch(checked = viewState.downloadOverMobileData, onCheckedChange = null)
    }
  }
}

@Composable
private fun DownloadRow(
  download: DriveDownloadViewState,
  shape: Shape,
  onRemove: () -> Unit,
  onRetry: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  val state = download.state
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .background(colors.surfaceContainerHigh, shape)
        .heightIn(min = 72.dp)
        .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    AsyncImage(
      modifier = Modifier.size(48.dp).clip(RoundedCornerShape(percent = 12)),
      model = rememberCoverThumbnailRequest(download.cover),
      placeholder = ColorPainter(colors.surfaceContainerHighest),
      error = painterResource(UiR.drawable.album_art),
      contentScale = ContentScale.Crop,
      contentDescription = null,
    )
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1F)) {
      Text(
        text = download.name,
        style = MaterialTheme.typography.bodyLarge.bookText(),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text =
          when (state) {
            is BookDownloadState.Downloading ->
              when (state.waitingFor) {
                WaitingFor.Wifi -> stringResource(StringsR.string.book_download_waiting_for_wifi)
                WaitingFor.Connection ->
                  stringResource(StringsR.string.book_download_waiting_for_connection)
                null ->
                  if (state.totalBytes > 0) {
                    stringResource(
                      StringsR.string.book_download_progress,
                      Formatter.formatShortFileSize(context, state.downloadedBytes),
                      Formatter.formatShortFileSize(context, state.totalBytes),
                    )
                  } else {
                    NumberFormat.getPercentInstance().format(state.progress)
                  }
              }
            is BookDownloadState.Downloaded -> Formatter.formatShortFileSize(context, state.bytes)
            BookDownloadState.Failed -> stringResource(StringsR.string.book_download_failed)
            BookDownloadState.NotDownloaded -> ""
          },
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        color = if (state == BookDownloadState.Failed) colors.error else colors.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (state is BookDownloadState.Downloading) {
        val progress by animateFloatAsState(state.progress, label = "downloadProgress")
        Spacer(Modifier.height(6.dp))
        val progressColor =
          if (state.waitingFor != null) colors.onSurfaceVariant else colors.primary
        LinearWavyProgressIndicator(
          progress = { progress },
          modifier = Modifier.fillMaxWidth(),
          color = progressColor,
          trackColor = progressColor.copy(alpha = 0.2F),
          amplitude = { if (state.waitingFor != null) 0F else 1F },
        )
      }
    }
    Spacer(Modifier.width(4.dp))
    if (state == BookDownloadState.Failed) {
      IconButton(onClick = onRetry) {
        Icon(
          painterResource(UiR.drawable.ic_replay),
          contentDescription = stringResource(StringsR.string.book_download_retry),
        )
      }
    }
    IconButton(onClick = onRemove) {
      if (state is BookDownloadState.Downloading) {
        Icon(
          painterResource(UiR.drawable.ic_close),
          contentDescription = stringResource(StringsR.string.book_download_stop),
        )
      } else {
        Icon(
          painterResource(UiR.drawable.ic_delete),
          contentDescription = stringResource(StringsR.string.book_download_remove),
        )
      }
    }
  }
}

@Composable
private fun FolderPickerSheet(
  state: DriveFolderBrowserState,
  onDismiss: () -> Unit,
  onSave: () -> Unit,
  onSelectRoot: (DriveRoot) -> Unit,
  onOpenFolder: (GoogleDriveFolder) -> Unit,
  onNavigateBreadcrumb: (Int) -> Unit,
  onToggleFolder: (GoogleDriveFolder) -> Unit,
  onRemoveSelectedFolder: (String) -> Unit,
  onRetryFolders: () -> Unit,
) {
  val sheetState =
    rememberBottomSheetState(
      initialValue = Hidden,
      enabledValues = setOf(Hidden, Expanded),
    )
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .heightIn(min = 360.dp, max = 560.dp)
          .navigationBarsPadding()
          .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
      Text(
        text = stringResource(StringsR.string.google_drive_folders_title),
        style = MaterialTheme.typography.titleLargeEmphasized,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = stringResource(StringsR.string.google_drive_folders_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(12.dp))
      GoogleDriveFolderBrowser(
        state = state,
        onSelectRoot = onSelectRoot,
        onOpenFolder = onOpenFolder,
        onNavigateBreadcrumb = onNavigateBreadcrumb,
        onToggleFolder = onToggleFolder,
        onRemoveSelectedFolder = onRemoveSelectedFolder,
        onRetry = onRetryFolders,
        modifier = Modifier.fillMaxWidth().weight(1F),
      )
      Spacer(Modifier.height(12.dp))
      Button(
        onClick = onSave,
        enabled = state.selectedFolders.isNotEmpty(),
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MediumContainerHeight),
      ) {
        Text(stringResource(StringsR.string.google_drive_settings_folders_save))
      }
    }
  }
}

@Composable
private fun SignOutSheet(
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  val sheetState =
    rememberBottomSheetState(
      initialValue = Hidden,
      enabledValues = setOf(Hidden, Expanded),
    )
  val scope = rememberCoroutineScope()
  var closing by remember { mutableStateOf(false) }
  val hideThen: (() -> Unit) -> Unit = { action ->
    if (!closing) {
      closing = true
      scope.launch {
        try {
          sheetState.hide()
        } finally {
          action()
        }
      }
    }
  }
  val colors = MaterialTheme.colorScheme
  ModalBottomSheet(
    onDismissRequest = { if (!closing) onDismiss() },
    sheetState = sheetState,
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      ShapedIcon(
        icon = UiR.drawable.ic_logout,
        shape = MaterialShapes.Clover4Leaf,
        containerColor = colors.errorContainer,
        contentColor = colors.onErrorContainer,
        size = 72.dp,
      )
      Spacer(Modifier.height(20.dp))
      Text(
        text = stringResource(StringsR.string.google_drive_sign_out_title),
        style = MaterialTheme.typography.headlineSmallEmphasized,
        textAlign = TextAlign.Center,
      )
      Spacer(Modifier.height(12.dp))
      Text(
        text = stringResource(StringsR.string.google_drive_sign_out_message),
        style = MaterialTheme.typography.bodyMedium,
        color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      Spacer(Modifier.height(24.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = { hideThen(onDismiss) },
          shapes = ButtonDefaults.shapes(),
          modifier = Modifier.weight(1F).heightIn(min = ButtonDefaults.MediumContainerHeight),
        ) {
          Text(stringResource(StringsR.string.common_dialog_cancel))
        }
        Button(
          onClick = { hideThen(onConfirm) },
          shapes = ButtonDefaults.shapes(),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = colors.error,
              contentColor = colors.onError,
            ),
          modifier = Modifier.weight(1F).heightIn(min = ButtonDefaults.MediumContainerHeight),
        ) {
          Text(stringResource(StringsR.string.audiobookshelf_settings_sign_out))
        }
      }
    }
  }
}

@Composable
@Preview
private fun GoogleDriveSettingsPreview() {
  VoiceTheme {
    GoogleDriveSettings(
      viewState =
        GoogleDriveSettingsViewState(
          email = "listener@example.com",
          status = GoogleDriveStatus.Connected,
          folders = listOf(GoogleDriveFolder("1", "Audiobooks")),
          usedBytes = 512_000_000L,
          downloads =
            listOf(
              DriveDownloadViewState(
                bookId = BookId("gdrive://folder/1"),
                name = "The Hobbit",
                cover = null,
                state = BookDownloadState.Downloaded(bytes = 512_000_000L),
              ),
            ),
          downloadOverMobileData = false,
        ),
      onBack = {},
      onChooseFolders = {},
      onDismissFolderPicker = {},
      onSaveFolders = {},
      onSelectRoot = {},
      onOpenFolder = {},
      onNavigateBreadcrumb = {},
      onToggleFolder = {},
      onRemoveSelectedFolder = {},
      onRetryFolders = {},
      onDownloadOverMobileDataChange = {},
      onRemoveDownload = {},
      onRetryDownload = {},
      onRemoveDownloads = {},
      onSignInAgain = {},
      onSyncNow = {},
      onSignOut = {},
      onDismissSignOut = {},
      onConfirmSignOut = {},
    )
  }
}
