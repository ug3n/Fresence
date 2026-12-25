package app.fresence

import android.os.Bundle
import androidx.activity.ComponentActivity
import app.fresence.service.toggleIncognito
import kotlinx.coroutines.launch

class IncognitoShortcutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.actions.launch { toggleIncognito() }
        finish()
    }
}
