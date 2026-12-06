package com.scantrader.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.scantrader.app.data.export.FriendShareIO
import com.scantrader.app.ui.navigation.AppNav
import com.scantrader.app.ui.theme.ScanTraderTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) takeIncomingShare(intent)
        setContent {
            ScanTraderTheme {
                AppNav()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeIncomingShare(intent)
    }

    /** A collection file sent by a friend: Home shows the import preview. */
    private fun takeIncomingShare(intent: Intent?) {
        val uri = FriendShareIO.incomingUri(intent) ?: return
        (application as ScanTraderApp).incomingShare.value = uri
    }
}
