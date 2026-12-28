package it.artlens.mobile.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LoginUiState(
    /** True to create an account, false to sign in. */
    val registering: Boolean = false,
    val busy: Boolean = false,
    val problem: AccountProblem? = null,
    val resetSent: Boolean = false,
)

/** After a successful access [Accounts.user] changes and the app replaces the login screen. */
class LoginViewModel(private val accounts: Accounts = it.artlens.mobile.auth.accounts) : ViewModel() {
    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    fun switchMode() {
        if (!_state.value.busy) _state.value = LoginUiState(registering = !_state.value.registering)
    }

    fun submit(email: String, password: String) = attempt(
        action = {
            if (_state.value.registering) accounts.register(email.trim(), password) else accounts.signIn(email.trim(), password)
        },
        // Ready for the next user, after "Esci".
        success = LoginUiState(),
    )

    fun resetPassword(email: String) {
        if (email.isBlank()) {
            _state.update { it.copy(problem = AccountProblem.BAD_EMAIL, resetSent = false) }
        } else {
            attempt({ accounts.sendPasswordReset(email.trim()) }, success = LoginUiState(resetSent = true))
        }
    }

    /** One request at a time: a second tap does nothing. */
    private fun attempt(action: suspend () -> AccountProblem?, success: LoginUiState) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, problem = null, resetSent = false) }
        viewModelScope.launch {
            val problem = action()
            _state.update { if (problem == null) success else it.copy(busy = false, problem = problem) }
        }
    }
}
