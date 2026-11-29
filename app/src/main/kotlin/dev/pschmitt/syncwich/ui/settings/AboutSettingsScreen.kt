package dev.pschmitt.syncwich.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.pschmitt.syncwich.BuildConfig
import dev.pschmitt.syncwich.R
import dev.pschmitt.syncwich.ui.theme.SyncwichTerracotta40
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

private const val REPOSITORY_URL = "https://github.com/pschmitt/syncwich"
private const val SPONSORS_URL = "https://github.com/sponsors/pschmitt"
private const val PRIVACY_URL = "https://github.com/pschmitt/syncwich/blob/main/PRIVACY.md"
private const val LICENSE_URL = "https://github.com/pschmitt/syncwich/blob/main/LICENSE"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onBuildTap: () -> Unit = {},
    onShowLibraries: () -> Unit = {},
    developerModeToast: Flow<String> = emptyFlow(),
    crashReportingEnabled: Boolean = true,
    onCrashReportingEnabledChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    var progressToast by remember { mutableStateOf<Toast?>(null) }
    DisposableEffect(Unit) { onDispose { progressToast?.cancel() } }
    LaunchedEffect(developerModeToast) {
        developerModeToast.collect { message ->
            progressToast?.cancel()
            progressToast = Toast.makeText(context, message, Toast.LENGTH_SHORT).also { it.show() }
        }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("About") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding).testTag("about-settings-list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                SettingsGroupCard(
                    title = "Syncwich",
                    icon = Icons.Filled.Info,
                    headerContent = {
                        Box(
                            modifier =
                                Modifier.size(64.dp)
                                    .background(SyncwichTerracotta40, CircleShape)
                                    .padding(4.dp)
                                    .testTag("about-app-icon-background")
                        ) {
                            Image(
                                painter = painterResource(R.drawable.syncwich_icon),
                                contentDescription = "Syncwich app icon",
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    },
                ) {
                    AboutInfoRow(
                        icon = Icons.Filled.Apps,
                        title = "Version",
                        subtitle = BuildConfig.VERSION_NAME,
                    )
                    AboutInfoRow(
                        icon = Icons.Filled.Description,
                        title = "License",
                        subtitle = "GPL-3.0",
                    )
                    BuildInfoRow(
                        context = context,
                        revision = BuildConfig.GIT_REVISION,
                        onBuildTap = onBuildTap,
                    )
                    AboutInfoRow(
                        icon = Icons.Filled.DateRange,
                        title = "Build date",
                        subtitle = BuildConfig.BUILD_DATE,
                    )
                    AboutInfoRow(
                        icon = Icons.Filled.Apps,
                        title = "Build type",
                        subtitle = aboutBuildTypeLabel(BuildConfig.DEBUG),
                    )
                }
            }
            item {
                SettingsGroupCard(title = "Privacy", icon = Icons.Filled.Info) {
                    SettingsListItem(
                        modifier = Modifier.fillMaxWidth(),
                        leadingContent = { Icon(Icons.Filled.Info, contentDescription = null) },
                        headlineContent = { Text("Send crash reports") },
                        supportingContent = {
                            Text(
                                "Share crash diagnostics with the Syncwich developers. Recipe data, server URLs, and tokens are removed."
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = crashReportingEnabled,
                                onCheckedChange = onCrashReportingEnabledChange,
                                modifier = Modifier.testTag("crash-reporting-switch"),
                            )
                        },
                    )
                }
            }
            item {
                SettingsGroupCard(title = "Project", icon = Icons.Filled.Code) {
                    ExternalLinkRow(
                        context = context,
                        url = REPOSITORY_URL,
                        title = "GitHub repository",
                        subtitle = "View the source code and report issues",
                    )
                    ExternalLinkRow(
                        context = context,
                        url = SPONSORS_URL,
                        icon = Icons.Filled.Favorite,
                        title = "Sponsor the project",
                        subtitle = "Support development on GitHub Sponsors",
                    )
                    ExternalLinkRow(
                        context = context,
                        url = PRIVACY_URL,
                        title = "Privacy policy",
                        subtitle = "How Syncwich handles data and network access",
                    )
                    ExternalLinkRow(
                        context = context,
                        url = LICENSE_URL,
                        title = "License",
                        subtitle = "Syncwich is free software under GPL-3.0",
                    )
                    SettingsListItem(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.Button, onClick = onShowLibraries)
                                .semantics { role = Role.Button },
                        leadingContent = {
                            Icon(Icons.AutoMirrored.Filled.LibraryBooks, contentDescription = null)
                        },
                        headlineContent = { Text("Libraries") },
                        supportingContent = { Text("Open-source dependencies and their licenses") },
                        trailingContent = {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                        },
                    )
                }
            }
        }
    }
}

internal fun aboutBuildTypeLabel(isDebug: Boolean): String =
    if (isDebug) "Debug build" else "Release build"

internal fun githubCommitUrl(revision: String): String? {
    val candidate = revision.trim().removeSuffix("-dirty")
    val commit = Regex("(?i)(?:^|-)g?([0-9a-f]{7,40})$").find(candidate)?.groupValues?.get(1)
    return commit?.let { "$REPOSITORY_URL/commit/$it" }
}

@Composable
private fun BuildInfoRow(
    context: Context,
    revision: String,
    onBuildTap: () -> Unit,
) {
    val commitUrl = githubCommitUrl(revision)
    SettingsListItem(
        modifier =
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onBuildTap).semantics {
                contentDescription = "Build $revision"
                role = Role.Button
            },
        leadingContent = { Icon(Icons.Filled.Tag, contentDescription = null) },
        headlineContent = { Text("Build") },
        supportingContent = { Text(revision) },
        trailingContent =
            commitUrl?.let { url ->
                {
                    IconButton(
                        onClick = {
                            ContextCompat.startActivity(
                                context,
                                Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                                null,
                            )
                        },
                        modifier = Modifier.semantics { contentDescription = "Open commit" },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                        )
                    }
                }
            },
    )
}

@Composable
private fun AboutInfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
) {
    SettingsListItem(
        leadingContent = { Icon(icon, contentDescription = null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
    )
}

@Composable
private fun ExternalLinkRow(
    context: Context,
    url: String,
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Filled.Public,
) {
    SettingsListItem(
        modifier =
            Modifier.clickable(role = Role.Button) {
                    ContextCompat.startActivity(
                        context,
                        Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                        null,
                    )
                }
                .semantics { role = Role.Button },
        leadingContent = { Icon(icon, contentDescription = null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open link")
        },
    )
}
