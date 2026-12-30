package it.artlens.mobile.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {
    private val accounts = FakeAccounts()
    private val login = LoginViewModel(accounts)

    @Before
    fun start() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun stop() = Dispatchers.resetMain()

    @Test
    fun `a second tap does nothing while waiting`() {
        login.submit("a@example.org", "secret1")
        login.submit("a@example.org", "secret1")
        login.switchMode()
        login.resetPassword("a@example.org")
        assertEquals(listOf("signIn a@example.org secret1"), accounts.calls)
        assertTrue(login.state.value.busy)
        assertFalse(login.state.value.registering)
    }

    @Test
    fun `the mode chooses between access and new account`() {
        accounts.answer.complete(null)
        login.switchMode()
        login.submit("a@example.org", "secret1")
        assertEquals(listOf("register a@example.org secret1"), accounts.calls)
        // Ready for another user.
        assertEquals(LoginUiState(), login.state.value)
    }

    @Test
    fun `spaces are removed from the email and never from the password`() {
        login.submit(" a@example.org ", " secret ")
        assertEquals(listOf("signIn a@example.org  secret "), accounts.calls)
    }

    @Test
    fun `a problem is shown until the next attempt`() {
        accounts.answer.complete(AccountProblem.OFFLINE)
        login.submit("a@example.org", "secret1")
        assertEquals(LoginUiState(problem = AccountProblem.OFFLINE), login.state.value)
        accounts.answer = CompletableDeferred()
        login.submit("a@example.org", "secret1")
        assertNull(login.state.value.problem)
    }

    @Test
    fun `the reset needs an email`() {
        login.resetPassword("  ")
        assertEquals(AccountProblem.BAD_EMAIL, login.state.value.problem)
        assertTrue(accounts.calls.isEmpty())
        accounts.answer.complete(null)
        login.resetPassword("a@example.org")
        assertEquals(LoginUiState(resetSent = true), login.state.value)
    }

    @Test
    fun `unknown email and wrong password are the same problem`() {
        listOf("ERROR_USER_NOT_FOUND", "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL").forEach {
            assertEquals(AccountProblem.WRONG_CREDENTIALS, accountProblem(it))
        }
        assertEquals(AccountProblem.OTHER, accountProblem("ERROR_NEVER_SEEN"))
    }

    /** Each call waits for [answer]. */
    private class FakeAccounts : Accounts {
        val calls = mutableListOf<String>()
        var answer = CompletableDeferred<AccountProblem?>()
        override val user = MutableStateFlow<User?>(null)

        override suspend fun signIn(email: String, password: String) = call("signIn $email $password")
        override suspend fun register(email: String, password: String) = call("register $email $password")
        override suspend fun sendPasswordReset(email: String) = call("reset $email")
        override fun signOut() = Unit
        override suspend fun token(refresh: Boolean): String? = null

        private suspend fun call(name: String): AccountProblem? {
            calls += name
            return answer.await()
        }
    }
}
