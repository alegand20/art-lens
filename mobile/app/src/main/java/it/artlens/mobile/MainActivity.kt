package it.artlens.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import it.artlens.mobile.auth.LoginScreen
import it.artlens.mobile.auth.accounts
import it.artlens.mobile.testscreen.RecognitionTestScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SingletonImageLoader.setSafe(::webImageLoader)
        setContent {
            MaterialTheme {
                val user by accounts.user.collectAsStateWithLifecycle()
                if (user == null) LoginScreen() else RecognitionTestScreen()
            }
        }
    }
}
