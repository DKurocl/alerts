package ua.olex.alerts

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import ua.olex.family.FamilyTheme
import ua.olex.family.PageScaffold
import ua.olex.family.RevealState
import ua.olex.family.SplashHandoff
import ua.olex.family.splashReveal

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val reveal = RevealState(start = if (savedInstanceState == null) 0f else 1f)
        SplashHandoff.install(this, reveal)
        window.decorView.postDelayed({ if (reveal.value < 1f) reveal.value = 1f }, 1500)
        setContent {
            FamilyTheme {
                AlertsShell(Modifier.splashReveal(reveal))
            }
        }
    }
}

@Composable
internal fun AlertsShell(modifier: Modifier = Modifier) {
    PageScaffold(
        title = stringResource(R.string.app_name),
        onBack = null,
        modifier = modifier,
    ) {}
}
