package it.artlens.mobile.auth

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.ActionButton
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.R

/** Sign in, new account and forgotten password. */
@Composable
fun LoginScreen(viewModel: LoginViewModel = viewModel { LoginViewModel() }) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    // Not saveable: Android would write it in the saved state of the app.
    var password by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val complete = email.isNotBlank() && password.isNotEmpty() && !state.busy
    val submit = {
        focus.clearFocus()
        viewModel.submit(email, password)
    }

    Scaffold { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
            Text(
                stringResource(if (state.registering) R.string.login_register_intro else R.string.login_intro),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (BuildConfig.SIMULATED_ACCOUNTS) {
                Text(stringResource(R.string.login_simulated), color = MaterialTheme.colorScheme.error)
            }
            OutlinedTextField(
                email,
                { email = it },
                Modifier.fillMaxWidth().semantics { contentType = ContentType.EmailAddress },
                enabled = !state.busy,
                label = { Text(stringResource(R.string.login_email)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                singleLine = true,
            )
            PasswordField(password, { password = it }, state, onDone = { if (complete) submit() })
            Message(state)
            ActionButton(
                stringResource(
                    when {
                        state.busy -> R.string.login_wait
                        state.registering -> R.string.login_register
                        else -> R.string.login_sign_in
                    },
                ),
                submit,
                main = true,
                enabled = complete,
            )
            ActionButton(
                stringResource(if (state.registering) R.string.login_have_account else R.string.login_new_account),
                viewModel::switchMode,
                enabled = !state.busy,
            )
            if (!state.registering) {
                ActionButton(
                    stringResource(R.string.login_forgot),
                    {
                        focus.clearFocus()
                        viewModel.resetPassword(email)
                    },
                    enabled = !state.busy,
                )
            }
        }
    }
}

@Composable
private fun PasswordField(password: String, onChange: (String) -> Unit, state: LoginUiState, onDone: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        password,
        onChange,
        Modifier.fillMaxWidth().semantics {
            contentType = if (state.registering) ContentType.NewPassword else ContentType.Password
        },
        enabled = !state.busy,
        label = { Text(stringResource(R.string.login_password)) },
        supportingText = if (state.registering) ({ Text(stringResource(R.string.login_password_rule)) }) else null,
        trailingIcon = {
            TextButton({ visible = !visible }) {
                Text(stringResource(if (visible) R.string.login_hide else R.string.login_show), maxLines = 1)
            }
        },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        singleLine = true,
    )
}

/** Also read aloud by the screen reader when it changes. */
@Composable
private fun Message(state: LoginUiState) {
    val modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    state.problem?.let { Text(stringResource(it.message()), modifier, color = MaterialTheme.colorScheme.error) }
    if (state.resetSent) Text(stringResource(R.string.login_reset_sent), modifier)
}

@StringRes
private fun AccountProblem.message(): Int = when (this) {
    AccountProblem.WRONG_CREDENTIALS -> R.string.login_problem_credentials
    AccountProblem.BAD_EMAIL -> R.string.login_problem_email
    AccountProblem.WEAK_PASSWORD -> R.string.login_problem_password
    AccountProblem.EMAIL_IN_USE -> R.string.login_problem_in_use
    AccountProblem.DISABLED -> R.string.login_problem_disabled
    AccountProblem.OFFLINE -> R.string.login_problem_offline
    AccountProblem.TOO_MANY_ATTEMPTS -> R.string.login_problem_too_many
    AccountProblem.NOT_ENABLED -> R.string.login_problem_not_enabled
    AccountProblem.OTHER -> R.string.login_problem_other
}
