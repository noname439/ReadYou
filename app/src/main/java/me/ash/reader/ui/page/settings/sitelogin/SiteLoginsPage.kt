package me.ash.reader.ui.page.settings.sitelogin

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.KeyOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import me.ash.reader.R
import me.ash.reader.infrastructure.sitelogin.SiteLogin
import me.ash.reader.infrastructure.sitelogin.SiteLoginStatus
import me.ash.reader.infrastructure.sitelogin.siteLoginPresets
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RadioDialog
import me.ash.reader.ui.component.base.RadioDialogOption
import me.ash.reader.ui.component.base.TextFieldDialog
import me.ash.reader.ui.component.base.Tips
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.page.settings.SettingItem
import me.ash.reader.ui.theme.palette.onLight

@Composable
fun SiteLoginsPage(
    viewModel: SiteLoginViewModel = hiltViewModel(),
    onBack: () -> Unit,
    navigateToLogin: (domain: String) -> Unit,
) {
    val sites = viewModel.sites.collectAsStateValue()
    var addDialogVisible by remember { mutableStateOf(false) }
    var otherDialogVisible by remember { mutableStateOf(false) }
    var otherError by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<SiteLogin?>(null) }
    val invalidText = stringResource(R.string.site_login_invalid)

    RYScaffold(
        containerColor =
            MaterialTheme.colorScheme.surface onLight MaterialTheme.colorScheme.inverseOnSurface,
        navigationIcon = {
            FeedbackIconButton(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onBack,
            )
        },
        content = {
            LazyColumn {
                item { DisplayText(text = stringResource(R.string.site_logins), desc = "") }
                if (sites.isEmpty()) {
                    item {
                        Text(
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                            text = stringResource(R.string.site_logins_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(sites, key = { it.domain }) { site ->
                    val status = viewModel.status(site)
                    SettingItem(
                        title = site.name,
                        desc =
                            when (status) {
                                SiteLoginStatus.LoggedIn ->
                                    stringResource(
                                        R.string.site_login_logged_in,
                                        DateUtils.getRelativeTimeSpanString(site.loggedInAt)
                                            .toString(),
                                    )
                                SiteLoginStatus.Expired ->
                                    stringResource(R.string.site_login_expired)
                                SiteLoginStatus.NotLoggedIn ->
                                    stringResource(R.string.site_login_not_logged_in)
                            },
                        icon =
                            when (status) {
                                SiteLoginStatus.LoggedIn -> Icons.Outlined.LockOpen
                                SiteLoginStatus.Expired -> Icons.Outlined.KeyOff
                                SiteLoginStatus.NotLoggedIn -> Icons.Outlined.Lock
                            },
                        separatedActions = true,
                        onClick = { navigateToLogin(site.domain) },
                    ) {
                        IconButton(onClick = { removing = site }) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.site_login_remove),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item {
                    SettingItem(
                        title = stringResource(R.string.site_login_add),
                        icon = Icons.Outlined.Add,
                        onClick = { addDialogVisible = true },
                    )
                }
                item {
                    Spacer(modifier = Modifier.height(16.dp))
                    Tips(text = stringResource(R.string.site_logins_info))
                    Spacer(modifier = Modifier.height(24.dp))
                    Spacer(
                        modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)
                    )
                }
            }
        },
    )

    val added = sites.map { it.domain }.toSet()
    RadioDialog(
        visible = addDialogVisible,
        title = stringResource(R.string.site_login_add),
        options =
            siteLoginPresets
                .filter { it.domain !in added }
                .map { preset ->
                    RadioDialogOption(
                        text = preset.name,
                        onClick = {
                            addDialogVisible = false
                            viewModel.add(preset)?.let { navigateToLogin(it.domain) }
                        },
                    )
                } +
                RadioDialogOption(
                    text = stringResource(R.string.site_login_other),
                    onClick = {
                        addDialogVisible = false
                        otherError = ""
                        otherDialogVisible = true
                    },
                ),
        onDismissRequest = { addDialogVisible = false },
    )

    TextFieldDialog(
        visible = otherDialogVisible,
        title = stringResource(R.string.site_login_add),
        icon = Icons.Outlined.Key,
        placeholder = stringResource(R.string.site_login_other_hint),
        errorText = otherError,
        confirmText = stringResource(R.string.add),
        onDismissRequest = { otherDialogVisible = false },
        onConfirm = { input ->
            val site = viewModel.addCustom(input)
            if (site == null) {
                otherError = invalidText
            } else {
                otherDialogVisible = false
                navigateToLogin(site.domain)
            }
        },
    )

    RYDialog(
        visible = removing != null,
        onDismissRequest = { removing = null },
        icon = { Icon(imageVector = Icons.Outlined.Delete, contentDescription = null) },
        title = { Text(text = stringResource(R.string.site_login_remove)) },
        text = {
            Text(text = stringResource(R.string.site_login_remove_confirm, removing?.name ?: ""))
        },
        confirmButton = {
            TextButton(
                onClick = {
                    removing?.let { viewModel.remove(it.domain) }
                    removing = null
                }
            ) {
                Text(text = stringResource(R.string.delete))
            }
        },
        dismissButton = {
            TextButton(onClick = { removing = null }) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )
}
