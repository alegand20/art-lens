package it.artlens.mobile.auth

import kotlinx.coroutines.flow.StateFlow

data class User(val id: String, val email: String)

/** Why an access did not succeed. The screen has one message for each. */
enum class AccountProblem {
    WRONG_CREDENTIALS, BAD_EMAIL, WEAK_PASSWORD, EMAIL_IN_USE, DISABLED, OFFLINE, TOO_MANY_ATTEMPTS, NOT_ENABLED, OTHER
}

/** Access with email and password. The app never saves the password. */
interface Accounts {
    /** Null when nobody is signed in. Known at once also without network, because the access stays on the phone. */
    val user: StateFlow<User?>

    /** Each of these returns null when it succeeds. */
    suspend fun signIn(email: String, password: String): AccountProblem?

    suspend fun register(email: String, password: String): AccountProblem?

    /** It succeeds also when nobody has this email, not to tell strangers who is registered. */
    suspend fun sendPasswordReset(email: String): AccountProblem?

    fun signOut()

    /**
     * Token that tells edge and cloud who the user is. It lasts one hour and is renewed when needed.
     *
     * @param refresh true to renew it now, after a refusal.
     * @return null when it cannot be renewed: no Internet, or the account does not exist any more. In the second case
     * the user is also signed out.
     */
    suspend fun token(refresh: Boolean): String?
}
