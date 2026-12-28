package it.artlens.mobile.auth

import android.util.Log
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseUser
import it.artlens.mobile.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** The accounts of the whole app. */
val accounts: Accounts by lazy {
    val firebase = FirebaseAuth.getInstance()
    // Test accounts on the computer, see README. The login screen declares it.
    if (BuildConfig.SIMULATED_ACCOUNTS) firebase.useEmulator("localhost", 9099)
    FirebaseAccounts(firebase)
}

class FirebaseAccounts(private val firebase: FirebaseAuth) : Accounts {
    private val _user = MutableStateFlow(firebase.currentUser?.toUser())
    override val user: StateFlow<User?> = _user.asStateFlow()

    init {
        firebase.addAuthStateListener { _user.value = it.currentUser?.toUser() }
    }

    override suspend fun signIn(email: String, password: String) =
        attempt { firebase.signInWithEmailAndPassword(email, password).await() }

    override suspend fun register(email: String, password: String) =
        attempt { firebase.createUserWithEmailAndPassword(email, password).await() }

    override suspend fun sendPasswordReset(email: String): AccountProblem? {
        firebase.useAppLanguage()
        val problem = attempt { firebase.sendPasswordResetEmail(email).await() }
        return problem.takeIf { it != AccountProblem.WRONG_CREDENTIALS }
    }

    override fun signOut() = firebase.signOut()

    override suspend fun token(refresh: Boolean): String? {
        val user = firebase.currentUser ?: return null
        return try {
            withTimeoutOrNull(TOKEN_TIMEOUT) { user.getIdToken(refresh).await().token }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthInvalidUserException) {
            Log.w(TAG, "the account is not valid any more: ${e.errorCode}")
            signOut()
            null
        } catch (e: Exception) {
            Log.w(TAG, "token not renewed: ${e::class.simpleName}")
            null
        }
    }

    /** Only the kind of error is logged: the messages of Firebase could contain the email. */
    private suspend fun attempt(action: suspend () -> Unit): AccountProblem? = try {
        if (withTimeoutOrNull(ACCESS_TIMEOUT) { action(); true } == null) AccountProblem.OFFLINE else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val problem = when (e) {
            is FirebaseNetworkException -> AccountProblem.OFFLINE
            is FirebaseTooManyRequestsException -> AccountProblem.TOO_MANY_ATTEMPTS
            is FirebaseAuthException -> accountProblem(e.errorCode)
            // Firebase gives no code when the access has never been configured in the project.
            else -> if ("CONFIGURATION_NOT_FOUND" in e.message.orEmpty()) AccountProblem.NOT_ENABLED else AccountProblem.OTHER
        }
        Log.w(TAG, "access failed: $problem, ${e::class.simpleName} ${(e as? FirebaseAuthException)?.errorCode.orEmpty()}")
        problem
    }

    private fun FirebaseUser.toUser() = User(uid, email.orEmpty())

    private companion object {
        const val TAG = "Accounts"
        val ACCESS_TIMEOUT = 20.seconds
        val TOKEN_TIMEOUT = 10.seconds
    }
}

/** @param code of `FirebaseAuthException`. Unknown email and wrong password are on purpose the same problem. */
internal fun accountProblem(code: String): AccountProblem = when (code) {
    "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND" -> AccountProblem.WRONG_CREDENTIALS
    "ERROR_INVALID_EMAIL" -> AccountProblem.BAD_EMAIL
    "ERROR_WEAK_PASSWORD", "ERROR_PASSWORD_DOES_NOT_MEET_REQUIREMENTS" -> AccountProblem.WEAK_PASSWORD
    "ERROR_EMAIL_ALREADY_IN_USE" -> AccountProblem.EMAIL_IN_USE
    "ERROR_USER_DISABLED" -> AccountProblem.DISABLED
    "ERROR_OPERATION_NOT_ALLOWED" -> AccountProblem.NOT_ENABLED
    else -> AccountProblem.OTHER
}
