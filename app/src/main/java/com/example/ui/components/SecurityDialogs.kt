package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.security.SecurityManager
import com.example.ui.theme.LocalNetSwitchColors

@Composable
fun InstallActivationScreen(
    errorMessage: String?,
    onSubmitCode: (String) -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalNetSwitchColors.current
    var code by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .imePadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 2.dp,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = semantic.allowGreen.copy(alpha = 0.16f),
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = stringResource(R.string.app_name),
                            tint = semantic.allowGreen,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.activation_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = stringResource(R.string.activation_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(24.dp))

                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        if (errorMessage != null) onClearError()
                    },
                    label = { Text(stringResource(R.string.activation_password_label)) },
                    placeholder = { Text(stringResource(R.string.activation_password_hint)) },
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText = if (errorMessage != null) {
                        { Text(errorMessage) }
                    } else {
                        null
                    },
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { onSubmitCode(code) },
                    ),
                    trailingIcon = {
                        IconButton(
                            onClick = { passwordVisible = !passwordVisible },
                            modifier = Modifier.testTag("activation_toggle_visibility"),
                        ) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    Icons.Default.VisibilityOff
                                } else {
                                    Icons.Default.Visibility
                                },
                                contentDescription = if (passwordVisible) {
                                    stringResource(R.string.hide_password)
                                } else {
                                    stringResource(R.string.show_password)
                                },
                            )
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = semantic.allowGreen,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activation_password_input"),
                )

                Spacer(modifier = Modifier.height(20.dp))

                Button(
                    onClick = { onSubmitCode(code) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = semantic.allowGreen,
                        contentColor = Color.White,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("activation_unlock_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.activation_unlock_button),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = stringResource(R.string.activation_footer_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
fun UnlockFirewallDialog(
    errorMessage: String?,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
    onClearError: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = stringResource(R.string.firewall_locked_title),
                tint = semantic.bypassOrange,
            )
        },
        title = {
            Text(
                text = stringResource(R.string.firewall_locked_title),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.firewall_locked_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PasswordField(
                    value = password,
                    onValueChange = {
                        password = it
                        if (errorMessage != null) onClearError()
                    },
                    label = stringResource(R.string.firewall_password_label),
                    visible = visible,
                    onToggleVisible = { visible = !visible },
                    errorText = errorMessage,
                    imeAction = ImeAction.Done,
                    onDone = { onSubmit(password) },
                    inputTestTag = "unlock_firewall_input",
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(password) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = semantic.allowGreen,
                    contentColor = Color.White,
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("unlock_firewall_confirm"),
            ) {
                Text(stringResource(R.string.unlock_action))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("unlock_firewall_cancel"),
            ) {
                Text(stringResource(R.string.cancel_action))
            }
        },
    )
}

private enum class PasswordDialogMode {
    SET,
    CHANGE,
    REMOVE,
}

@Composable
fun ManageFirewallPasswordDialog(
    hasExistingPassword: Boolean,
    errorMessage: String?,
    onSetPassword: (String) -> Unit,
    onChangePassword: (current: String, new: String) -> Unit,
    onRemovePassword: (current: String) -> Unit,
    onDismiss: () -> Unit,
    onClearError: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    var mode by remember(hasExistingPassword) {
        mutableStateOf(if (hasExistingPassword) PasswordDialogMode.CHANGE else PasswordDialogMode.SET)
    }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPasswords by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val minLength = SecurityManager.MIN_FIREWALL_PASSWORD_LENGTH
    val displayedError = localError ?: errorMessage

    val submit: () -> Unit = {
        localError = null
        onClearError()
        when (mode) {
            PasswordDialogMode.SET -> when {
                newPassword.length < minLength -> {
                    localError = "Password must be at least $minLength characters."
                }
                newPassword != confirmPassword -> {
                    localError = "Passwords do not match."
                }
                else -> onSetPassword(newPassword)
            }
            PasswordDialogMode.CHANGE -> when {
                currentPassword.isEmpty() -> {
                    localError = "Enter your current password."
                }
                newPassword.length < minLength -> {
                    localError = "New password must be at least $minLength characters."
                }
                newPassword != confirmPassword -> {
                    localError = "New passwords do not match."
                }
                else -> onChangePassword(currentPassword, newPassword)
            }
            PasswordDialogMode.REMOVE -> {
                if (currentPassword.isEmpty()) {
                    localError = "Enter your current password to remove it."
                } else {
                    onRemovePassword(currentPassword)
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when (mode) {
                    PasswordDialogMode.SET -> stringResource(R.string.set_firewall_password_title)
                    PasswordDialogMode.CHANGE -> stringResource(R.string.change_firewall_password_title)
                    PasswordDialogMode.REMOVE -> stringResource(R.string.remove_firewall_password_title)
                },
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasExistingPassword) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ModeTogglePill(
                            text = "Change",
                            selected = mode == PasswordDialogMode.CHANGE,
                            onClick = {
                                mode = PasswordDialogMode.CHANGE
                                localError = null
                                onClearError()
                            },
                            testTag = "password_mode_change",
                            modifier = Modifier.weight(1f),
                        )
                        ModeTogglePill(
                            text = "Remove",
                            selected = mode == PasswordDialogMode.REMOVE,
                            onClick = {
                                mode = PasswordDialogMode.REMOVE
                                localError = null
                                onClearError()
                            },
                            testTag = "password_mode_remove",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Text(
                    text = when (mode) {
                        PasswordDialogMode.SET -> stringResource(R.string.set_firewall_password_desc)
                        PasswordDialogMode.CHANGE -> stringResource(R.string.change_firewall_password_desc)
                        PasswordDialogMode.REMOVE -> stringResource(R.string.remove_firewall_password_desc)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (mode == PasswordDialogMode.CHANGE || mode == PasswordDialogMode.REMOVE) {
                    PasswordField(
                        value = currentPassword,
                        onValueChange = {
                            currentPassword = it
                            localError = null
                            if (errorMessage != null) onClearError()
                        },
                        label = stringResource(R.string.current_password_label),
                        visible = showPasswords,
                        onToggleVisible = { showPasswords = !showPasswords },
                        errorText = if (mode == PasswordDialogMode.REMOVE) displayedError else null,
                        imeAction = if (mode == PasswordDialogMode.REMOVE) ImeAction.Done else ImeAction.Next,
                        onDone = { if (mode == PasswordDialogMode.REMOVE) submit() },
                        inputTestTag = "current_firewall_password_input",
                    )
                }

                if (mode == PasswordDialogMode.SET || mode == PasswordDialogMode.CHANGE) {
                    PasswordField(
                        value = newPassword,
                        onValueChange = {
                            newPassword = it
                            localError = null
                            if (errorMessage != null) onClearError()
                        },
                        label = stringResource(R.string.new_password_label),
                        visible = showPasswords,
                        onToggleVisible = { showPasswords = !showPasswords },
                        errorText = null,
                        imeAction = ImeAction.Next,
                        onDone = {},
                        inputTestTag = "new_firewall_password_input",
                    )

                    PasswordField(
                        value = confirmPassword,
                        onValueChange = {
                            confirmPassword = it
                            localError = null
                            if (errorMessage != null) onClearError()
                        },
                        label = stringResource(R.string.confirm_password_label),
                        visible = showPasswords,
                        onToggleVisible = { showPasswords = !showPasswords },
                        errorText = displayedError,
                        imeAction = ImeAction.Done,
                        onDone = submit,
                        inputTestTag = "confirm_firewall_password_input",
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = submit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (mode == PasswordDialogMode.REMOVE) {
                        semantic.blockRed
                    } else {
                        semantic.allowGreen
                    },
                    contentColor = Color.White,
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("manage_password_confirm"),
            ) {
                Text(
                    text = when (mode) {
                        PasswordDialogMode.SET -> "Save Password"
                        PasswordDialogMode.CHANGE -> "Update"
                        PasswordDialogMode.REMOVE -> "Remove"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("manage_password_cancel"),
            ) {
                Text(stringResource(R.string.cancel_action))
            }
        },
    )
}

@Composable
private fun ModeTogglePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = modifier
            .height(48.dp)
            .testTag(testTag),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    errorText: String?,
    imeAction: ImeAction,
    onDone: () -> Unit,
    inputTestTag: String,
) {
    val semantic = LocalNetSwitchColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = errorText != null,
        supportingText = if (errorText != null) {
            { Text(errorText) }
        } else {
            null
        },
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onDone = { onDone() },
        ),
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    imageVector = if (visible) {
                        Icons.Default.VisibilityOff
                    } else {
                        Icons.Default.Visibility
                    },
                    contentDescription = if (visible) {
                        stringResource(R.string.hide_password)
                    } else {
                        stringResource(R.string.show_password)
                    },
                )
            }
        },
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = semantic.allowGreen,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(inputTestTag),
    )
}
