@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package voice.features.googledrive.login

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.common.rootGraphAs
import voice.core.googledrive.GoogleDriveFolder
import voice.core.strings.R as StringsR
import voice.core.ui.AuroraBackground
import voice.core.ui.OnboardingButton
import voice.core.ui.OnboardingScaffold
import voice.core.ui.OnboardingStep
import voice.core.ui.R as UiR
import voice.core.ui.VoiceTheme
import voice.core.ui.rememberAnimationClock
import voice.features.googledrive.views.CloudHero
import voice.features.googledrive.views.DriveFolderBrowserState
import voice.features.googledrive.views.DriveRoot
import voice.features.googledrive.views.GoogleDriveFolderBrowser
import voice.navigation.Destination
import voice.navigation.NavEntryProvider
import voice.navigation.Origin

@ContributesTo(AppScope::class)
interface GoogleDriveLoginGraph {
  val googleDriveLoginViewModelFactory: GoogleDriveLoginViewModel.Factory
}

@BindingContainer
@ContributesTo(AppScope::class)
object GoogleDriveLoginProvider {

  @Provides
  @IntoSet
  fun googleDriveLoginNavEntryProvider(): NavEntryProvider<*> =
    NavEntryProvider<Destination.GoogleDriveLogin> { key ->
      NavEntry(key) {
        GoogleDriveLogin(origin = key.origin, renew = key.renew)
      }
    }
}

@Composable
private fun GoogleDriveLogin(
  origin: Origin,
  renew: Boolean,
) {
  val viewModel =
    retain(origin.name, renew) {
      rootGraphAs<GoogleDriveLoginGraph>().googleDriveLoginViewModelFactory.create(origin, renew)
    }
  BackHandler(onBack = viewModel::onBack)
  GoogleDriveLogin(
    state = viewModel.viewState(),
    origin = origin,
    onBack = viewModel::onBack,
    onSignInClick = viewModel::onSignInClick,
    onSelectRoot = viewModel::onSelectRoot,
    onOpenFolder = viewModel::onOpenFolder,
    onNavigateBreadcrumb = viewModel::onNavigateBreadcrumb,
    onToggleFolder = viewModel::onToggleFolder,
    onRemoveSelectedFolder = viewModel::onRemoveSelectedFolder,
    onRetryFolders = viewModel::onRetryFolders,
    onConnect = viewModel::onConnect,
  )
}

@Composable
private fun GoogleDriveLogin(
  state: GoogleDriveLoginViewState,
  origin: Origin,
  onBack: () -> Unit,
  onSignInClick: () -> Unit,
  onSelectRoot: (DriveRoot) -> Unit,
  onOpenFolder: (GoogleDriveFolder) -> Unit,
  onNavigateBreadcrumb: (Int) -> Unit,
  onToggleFolder: (GoogleDriveFolder) -> Unit,
  onRemoveSelectedFolder: (String) -> Unit,
  onRetryFolders: () -> Unit,
  onConnect: () -> Unit,
) {
  val step =
    when (origin) {
      Origin.Default -> null
      Origin.Onboarding -> OnboardingStep.AddContent
    }
  when (state) {
    is GoogleDriveLoginViewState.SignIn ->
      OnboardingScaffold(
        step = step,
        onBack = onBack,
        title = stringResource(StringsR.string.google_drive_login_title),
        subtitle = stringResource(StringsR.string.google_drive_login_subtitle),
        hero = { clock -> CloudHero(clock = clock, modifier = Modifier.fillMaxSize()) },
        details = { SignInDetails(state) },
        actions = {
          if (state.busy) {
            Box(
              modifier = Modifier.fillMaxWidth().height(56.dp),
              contentAlignment = Alignment.Center,
            ) {
              LoadingIndicator(Modifier.size(48.dp))
            }
          } else {
            OnboardingButton(
              text = stringResource(StringsR.string.google_drive_login_action),
              onClick = onSignInClick,
              enabled = state.configured,
              trailingArrow = true,
            )
          }
        },
      )
    is GoogleDriveLoginViewState.Folders ->
      FoldersStep(
        state = state,
        onBack = onBack,
        onSelectRoot = onSelectRoot,
        onOpenFolder = onOpenFolder,
        onNavigateBreadcrumb = onNavigateBreadcrumb,
        onToggleFolder = onToggleFolder,
        onRemoveSelectedFolder = onRemoveSelectedFolder,
        onRetryFolders = onRetryFolders,
        onConnect = onConnect,
      )
  }
}

@Composable
private fun ColumnScope.SignInDetails(state: GoogleDriveLoginViewState.SignIn) {
  val errorText =
    when {
      !state.configured -> stringResource(StringsR.string.google_drive_login_not_configured)
      state.error != null -> state.error.message()
      else -> null
    }
  if (errorText != null) {
    Spacer(Modifier.height(20.dp))
    Surface(
      shape = MaterialTheme.shapes.large,
      color = MaterialTheme.colorScheme.errorContainer,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
        text = errorText,
        color = MaterialTheme.colorScheme.onErrorContainer,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        modifier =
          Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics {
            liveRegion = LiveRegionMode.Polite
          },
      )
    }
  }
}

@Composable
private fun GoogleDriveLoginError.message(): String =
  stringResource(
    when (this) {
      GoogleDriveLoginError.NotConfigured -> StringsR.string.google_drive_login_not_configured
      GoogleDriveLoginError.Cancelled -> StringsR.string.google_drive_login_error_cancelled
      GoogleDriveLoginError.NetworkError -> StringsR.string.google_drive_login_error_network
      GoogleDriveLoginError.Failed -> StringsR.string.google_drive_login_error_failed
      GoogleDriveLoginError.OtherAccount -> StringsR.string.google_drive_login_error_other_account
    },
  )

@Composable
private fun FoldersStep(
  state: GoogleDriveLoginViewState.Folders,
  onBack: () -> Unit,
  onSelectRoot: (DriveRoot) -> Unit,
  onOpenFolder: (GoogleDriveFolder) -> Unit,
  onNavigateBreadcrumb: (Int) -> Unit,
  onToggleFolder: (GoogleDriveFolder) -> Unit,
  onRemoveSelectedFolder: (String) -> Unit,
  onRetryFolders: () -> Unit,
  onConnect: () -> Unit,
) {
  val clock = rememberAnimationClock(running = true)
  Box(Modifier.fillMaxSize()) {
    AuroraBackground(
      clock = { clock.value },
      showStars = true,
      modifier = Modifier.fillMaxSize(),
    )
    Scaffold(
      containerColor = Color.Transparent,
      contentColor = MaterialTheme.colorScheme.onSurface,
      topBar = {
        LargeFlexibleTopAppBar(
          title = { Text(stringResource(StringsR.string.google_drive_folders_title)) },
          subtitle = { Text(stringResource(StringsR.string.google_drive_folders_subtitle)) },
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
        )
      },
    ) { contentPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 16.dp, vertical = 12.dp),
      ) {
        GoogleDriveFolderBrowser(
          state = state.browser,
          onSelectRoot = onSelectRoot,
          onOpenFolder = onOpenFolder,
          onNavigateBreadcrumb = onNavigateBreadcrumb,
          onToggleFolder = onToggleFolder,
          onRemoveSelectedFolder = onRemoveSelectedFolder,
          onRetry = onRetryFolders,
          modifier = Modifier.fillMaxWidth().weight(1F),
        )
        Spacer(Modifier.height(12.dp))
        if (state.busy) {
          Box(
            modifier = Modifier.fillMaxWidth().height(56.dp),
            contentAlignment = Alignment.Center,
          ) {
            LoadingIndicator(Modifier.size(48.dp))
          }
        } else {
          OnboardingButton(
            text = stringResource(StringsR.string.google_drive_folders_add),
            onClick = onConnect,
            enabled = state.canConnect,
            trailingArrow = true,
          )
        }
      }
    }
  }
}

@Composable
@Preview
private fun SignInPreview() {
  VoiceTheme {
    GoogleDriveLogin(
      state = GoogleDriveLoginViewState.SignIn(configured = false),
      origin = Origin.Onboarding,
      onBack = {},
      onSignInClick = {},
      onSelectRoot = {},
      onOpenFolder = {},
      onNavigateBreadcrumb = {},
      onToggleFolder = {},
      onRemoveSelectedFolder = {},
      onRetryFolders = {},
      onConnect = {},
    )
  }
}

@Composable
@Preview
private fun FoldersPreview() {
  VoiceTheme {
    GoogleDriveLogin(
      state =
        GoogleDriveLoginViewState.Folders(
          email = "listener@example.com",
          browser =
            DriveFolderBrowserState(
              folders =
                listOf(
                  GoogleDriveFolder("1", "Audiobooks"),
                  GoogleDriveFolder("2", "Podcasts"),
                ),
              selectedFolders = listOf(GoogleDriveFolder("1", "Audiobooks")),
            ),
        ),
      origin = Origin.Default,
      onBack = {},
      onSignInClick = {},
      onSelectRoot = {},
      onOpenFolder = {},
      onNavigateBreadcrumb = {},
      onToggleFolder = {},
      onRemoveSelectedFolder = {},
      onRetryFolders = {},
      onConnect = {},
    )
  }
}
